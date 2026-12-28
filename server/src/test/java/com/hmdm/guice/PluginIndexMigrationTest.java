package com.hmdm.guice;

import com.hmdm.plugin.guice.module.PluginPlatformLiquibaseResourceAccessor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import liquibase.change.core.RawSQLChange;
import liquibase.changelog.ChangeLogParameters;
import liquibase.database.core.PostgresDatabase;
import liquibase.parser.ChangeLogParserFactory;
import liquibase.precondition.core.PreconditionContainer.FailOption;
import liquibase.precondition.core.SqlPrecondition;
import liquibase.resource.DirectoryResourceAccessor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.function.Executable;
import static org.junit.jupiter.api.Assertions.*;

class PluginIndexMigrationTest {
    private static final List<String> CORE_LOGS = List.of(
            "server/src/main/resources/liquibase/db.changelog.xml",
            "notification/src/main/resources/liquibase/notification.changelog.xml");

    private DirectoryResourceAccessor repository() throws Exception {
        Path root = Path.of("").toAbsolutePath();
        return new DirectoryResourceAccessor(Files.isDirectory(root.resolve("server")) ? root : root.getParent());
    }

    @Test void packagedPluginPlatformCanOpenItsChangelog() throws Exception {
        var resource = PluginPlatformLiquibaseResourceAccessor.class.getResource("/liquibase/plugin.changelog.xml");
        assertNotNull(resource);
        try (var accessor = new PluginPlatformLiquibaseResourceAccessor();
             var streams = accessor.openStreams(null, resource.toExternalForm())) {
            assertEquals(1, streams.size());
            assertTrue(streams.iterator().next().read() >= 0);
        }
    }

    @Test void skippedIndexesAreNotRecordedAndMaintenanceSupportsRollback() throws Exception {
        var db = new PostgresDatabase();
        var checks = new ArrayList<Executable>();
        Path root = Path.of("").toAbsolutePath();
        if (!Files.isDirectory(root.resolve("plugins/audit"))) root = root.getParent();
        int creates = 0, cleanups = 0, guards = 0;
        try (var files = new DirectoryResourceAccessor(root.resolve("plugins"))) {
            for (String name : List.of("audit", "deviceinfo", "devicelog.postgres", "messaging", "push")) {
                String path = name.split("[.]")[0] + "/src/main/resources/liquibase/" + name + ".changelog.xml";
                var parser = ChangeLogParserFactory.getInstance().getParser(path, files);
                var log = parser.parse(path, new ChangeLogParameters(db), files);
                for (var change : log.getChangeSets()) {
                    String id = change.getId();
                    if (!id.contains("2026.06.17-idx-")) continue;
                    checks.add(() -> assertTrue(change.supportsRollback(db), id));
                    checks.add(() -> assertTrue(change.isAlwaysRun(), id));
                    if (id.endsWith("-guard")) {
                        guards++;
                        checks.add(() -> assertEquals(FailOption.WARN, change.getPreconditions().getOnFail(), id));
                    } else {
                        if (id.endsWith("-cleanup")) cleanups++;
                        else creates++;
                        checks.add(() -> assertFalse(change.isRunInTransaction(), id));
                        checks.add(() -> assertEquals(FailOption.CONTINUE, change.getPreconditions().getOnFail(), id));
                    }
                }
            }
        }
        assertEquals(9, creates, "create indexes");
        assertEquals(9, cleanups, "cleanup indexes");
        assertEquals(9, guards, "guard indexes");
        assertAll(checks);
    }

    @Test void coreAndNotificationConcurrentIndexesSupportRollbackAndRecovery() throws Exception {
        var db = new PostgresDatabase();
        var checks = new ArrayList<Executable>();
        int creates = 0, cleanups = 0;
        try (var files = repository()) {
            for (String path : CORE_LOGS) {
                var parser = ChangeLogParserFactory.getInstance().getParser(path, files);
                var log = parser.parse(path, new ChangeLogParameters(db), files);
                String guard = null;
                for (var change : log.getChangeSets()) {
                    String id = change.getId();
                    if (!id.contains("2026.12.23-idx-")) continue;
                    checks.add(() -> assertTrue(change.supportsRollback(db), id));
                    checks.add(() -> assertTrue(change.isAlwaysRun(), id));
                    checks.add(() -> assertFalse(change.isRunInTransaction(), id));
                    if (id.endsWith("-guard")) {
                        assertNull(guard, path);
                        assertEquals(FailOption.WARN, change.getPreconditions().getOnFail(), id);
                        var check = (SqlPrecondition) change.getPreconditions().getNestedPreconditions().getFirst();
                        assertEquals("OK", check.getExpectedResult());
                        guard = check.getSql();
                        continue;
                    }
                    checks.add(() -> assertEquals(FailOption.CONTINUE, change.getPreconditions().getOnFail(), id));
                    if (id.endsWith("-cleanup")) cleanups++;
                    else {
                        creates++;
                        assertNotNull(guard, id);
                        var sql = ((RawSQLChange) change.getChanges().getFirst()).getSql();
                        String index = sql.split("\\s+")[3];
                        assertTrue(guard.contains("'" + index + "'"), index);
                    }
                }
            }
        }
        assertEquals(12, creates, "core + notification create indexes");
        assertEquals(12, cleanups, "core + notification cleanup indexes");
        assertAll(checks);
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "HMDM_TEST_PG_URL", matches = "jdbc:postgresql:.*")
    void definitionGuardsReportOnlyConflictingIndexesOnRerun() throws Exception {
        try (var files = repository();
             var connection = DriverManager.getConnection(System.getenv("HMDM_TEST_PG_URL"));
             var statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.execute("""
                    CREATE TEMP TABLE alerts(customerId int, createTime bigint);
                    CREATE TEMP TABLE pendingPushes(status int, createTime bigint, sendTime bigint);
                    SET LOCAL search_path TO pg_temp;
                    CREATE INDEX alerts_customerid_createtime_idx ON alerts(customerId, createTime);
                    CREATE INDEX pendingpushes_status_createtime_idx ON pendingPushes(status, createTime);
                    """);
            for (String path : CORE_LOGS) {
                var parser = ChangeLogParserFactory.getInstance().getParser(path, files);
                var log = parser.parse(path, new ChangeLogParameters(new PostgresDatabase()), files);
                var guard = log.getChangeSets().stream().filter(c -> c.getId().endsWith("2026.12.23-idx-definition-guard"))
                        .findFirst().orElseThrow();
                var check = (SqlPrecondition) guard.getPreconditions().getNestedPreconditions().getFirst();
                assertEquals("OK", query(statement, check.getSql()));
                String index;
                if (path.startsWith("server/")) {
                    index = "alerts_customerid_createtime_idx";
                    statement.execute("DROP INDEX alerts_customerid_createtime_idx");
                    statement.execute("CREATE INDEX alerts_customerid_createtime_idx ON alerts(createTime, customerId)");
                } else {
                    index = "pendingpushes_status_sendtime_idx";
                    statement.execute("CREATE INDEX pendingpushes_status_sendtime_idx ON pendingPushes(status, sendTime) WHERE status = 1");
                }
                String warning = "Unexpected index definitions left unchanged: " + index;
                assertEquals(warning, query(statement, check.getSql()));
                assertEquals(warning, query(statement, check.getSql()));
            }
            connection.rollback();
        }
    }

    private String query(Statement statement, String sql) throws Exception {
        try (var result = statement.executeQuery(sql)) {
            assertTrue(result.next());
            return result.getString(1);
        }
    }
}
