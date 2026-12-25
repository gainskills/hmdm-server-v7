package com.hmdm.guice;

import com.hmdm.plugin.guice.module.PluginPlatformLiquibaseResourceAccessor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import liquibase.changelog.ChangeLogParameters;
import liquibase.database.core.PostgresDatabase;
import liquibase.parser.ChangeLogParserFactory;
import liquibase.precondition.core.PreconditionContainer.FailOption;
import liquibase.resource.DirectoryResourceAccessor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import static org.junit.jupiter.api.Assertions.*;

class PluginIndexMigrationTest {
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
        Path root = Path.of("").toAbsolutePath();
        if (!Files.isDirectory(root.resolve("server"))) root = root.getParent();
        int creates = 0, cleanups = 0;
        try (var files = new DirectoryResourceAccessor(root)) {
            for (String path : List.of(
                    "server/src/main/resources/liquibase/db.changelog.xml",
                    "notification/src/main/resources/liquibase/notification.changelog.xml")) {
                var parser = ChangeLogParserFactory.getInstance().getParser(path, files);
                var log = parser.parse(path, new ChangeLogParameters(db), files);
                for (var change : log.getChangeSets()) {
                    String id = change.getId();
                    if (!id.contains("2026.12.23-idx-")) continue;
                    checks.add(() -> assertTrue(change.supportsRollback(db), id));
                    checks.add(() -> assertTrue(change.isAlwaysRun(), id));
                    checks.add(() -> assertFalse(change.isRunInTransaction(), id));
                    checks.add(() -> assertEquals(FailOption.CONTINUE, change.getPreconditions().getOnFail(), id));
                    if (id.endsWith("-cleanup")) cleanups++;
                    else creates++;
                }
            }
        }
        assertEquals(12, creates, "core + notification create indexes");
        assertEquals(12, cleanups, "core + notification cleanup indexes");
        assertAll(checks);
    }
}
