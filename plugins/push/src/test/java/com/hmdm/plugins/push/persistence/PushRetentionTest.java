package com.hmdm.plugins.push.persistence;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hmdm.persistence.domain.User;
import com.hmdm.persistence.domain.UserRole;
import com.hmdm.persistence.domain.UserRolePermission;
import com.hmdm.plugins.push.persistence.mapper.PushMessageMapper;
import com.hmdm.plugins.push.persistence.domain.PushRetentionSettings;
import com.hmdm.security.SecurityContext;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import com.google.inject.Guice;
import org.mybatis.guice.MyBatisModule;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import liquibase.Liquibase;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.changelog.ChangeLogParameters;
import liquibase.changelog.DatabaseChangeLog;
import liquibase.database.core.PostgresDatabase;
import liquibase.database.jvm.JdbcConnection;
import liquibase.parser.ChangeLogParserFactory;
import liquibase.resource.ClassLoaderResourceAccessor;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.sql.PreparedStatement;
import java.lang.reflect.Proxy;
import java.lang.reflect.InvocationTargetException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicBoolean;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PushRetentionTest {
    @Test void fractionalRetentionCannotShortenTheDeletionWindow() {
        assertThrows(com.fasterxml.jackson.core.JsonProcessingException.class, () ->
                new ObjectMapper().readValue("{\"autoCleanup\":true,\"retentionDays\":1.9}", PushRetentionSettings.class));
    }

    private final PushMessageMapper mapper = mock(PushMessageMapper.class);
    private final PushDAO dao = new PushDAO(mapper);
    private final User user = new User();

    @BeforeEach void init() {
        user.setId(42);
        user.setCustomerId(10);
        user.setAllDevicesAvailable(true);
        var role = new UserRole();
        var permission = new UserRolePermission();
        permission.setName("plugin_push_delete");
        role.setPermissions(List.of(permission));
        user.setUserRole(role);
        SecurityContext.init(user);
    }

    @AfterEach void release() { SecurityContext.release(); }

    private PushRetentionSettings settings(boolean enabled, Integer days) {
        var value = new PushRetentionSettings();
        value.setAutoCleanup(enabled);
        value.setRetentionDays(days);
        return value;
    }

    private void save(PushRetentionSettings value) { dao.saveRetentionSettings(value); }

    @Test void missingPolicyReturnsOffAndNullWithoutWriting() {
        var value = dao.getRetentionSettings();
        assertFalse(value.isAutoCleanup());
        assertNull(value.getRetentionDays());
        verify(mapper).getRetentionSettings(10);
        verifyNoMoreInteractions(mapper);
    }

    @Test void enabledPolicyRequiresPositiveDays() {
        for (Integer days : new Integer[]{null, 0, -1}) {
            var value = settings(true, days);
            assertThrows(IllegalArgumentException.class, () -> save(value));
        }
        for (Integer days : new Integer[]{0, -1}) {
            var value = settings(false, days);
            assertThrows(IllegalArgumentException.class, () -> save(value));
        }
        verifyNoInteractions(mapper);
    }

    @Test void restrictedAndSendOnlyUsersCannotSavePolicy() {
        var value = settings(true, 7);
        user.setAllDevicesAvailable(false);
        assertThrows(com.hmdm.security.SecurityException.class, () -> save(value));
        user.setAllDevicesAvailable(true);
        user.getUserRole().getPermissions().getFirst().setName("plugin_push_send");
        assertThrows(com.hmdm.security.SecurityException.class, () -> save(value));
        verifyNoInteractions(mapper);
    }

    @Test void jsonCannotSupplyCustomerIdentityAndDaoUsesAuthenticatedTenant() throws Exception {
        var value = new ObjectMapper().readValue("{\"customerId\":20,\"autoCleanup\":true,\"retentionDays\":7}", PushRetentionSettings.class);
        assertEquals(7, value.getRetentionDays());
        save(value);
        assertEquals(10, value.getCustomerId());
        assertFalse(new ObjectMapper().writeValueAsString(value).contains("customerId"));
    }

    @Test void newManualPurgeRejectsDeleteAllAndRequiresDeletePermission() {
        for (int days : new int[]{0, -1}) assertThrows(IllegalArgumentException.class,
                () -> dao.purgeHistory(days));
        user.getUserRole().getPermissions().getFirst().setName("plugin_push_send");
        assertThrows(com.hmdm.security.SecurityException.class,
                () -> dao.purgeHistory(7));
        verifyNoInteractions(mapper);
    }

    @Test void manualBudgetReturnsActualCountsAndNeverUsesLegacyPurge() {
        when(mapper.deleteAccessibleHistoryBatch(eq(10), eq(42), anyLong(), eq(500))).thenReturn(500);
        assertEquals(Map.of("deletedCount", 50000, "limitReached", true), dao.purgeHistory(7));
        verify(mapper, times(100)).deleteAccessibleHistoryBatch(eq(10), eq(42), anyLong(), eq(500));
        verify(mapper, never()).purgeAccessibleOldMessages(anyLong(), anyInt(), anyInt());
    }

    @Test void manualFailureReportsCommittedCountWithoutLeakingCause() {
        when(mapper.deleteAccessibleHistoryBatch(eq(10), eq(42), anyLong(), eq(500)))
                .thenReturn(500).thenThrow(new IllegalStateException("private-message"));
        var failure = assertThrows(PushDAO.CleanupFailure.class, () -> dao.purgeHistory(7));
        assertEquals(Map.of("deletedCount", 500, "limitReached", false, "partialProgress", true), failure.getProgress());
        assertFalse(failure.toString().contains("private-message"));
        assertNull(failure.getCause());
    }

    @Test void invalidBatchBoundsDoNotReachDatabase() {
        assertThrows(IllegalArgumentException.class, () -> dao.deleteHistoryBatch(10, 100, 501));
        assertThrows(IllegalArgumentException.class, () -> dao.deleteHistoryBatch(0, 100, 500));
        assertThrows(IllegalArgumentException.class, () -> dao.deleteHistoryBatch(10, 100, 0));
        verifyNoInteractions(mapper);
    }

    @Test void guiceManualOrchestrationCommitsEachBatchAndRollsBackOnlyTheFailedBatch() throws Exception {
        var connection = mock(Connection.class);
        var autoCommit = new AtomicBoolean(true);
        when(connection.getAutoCommit()).thenAnswer(inv -> autoCommit.get());
        doAnswer(inv -> { autoCommit.set(inv.getArgument(0)); return null; })
                .when(connection).setAutoCommit(anyBoolean());
        var first = mock(PreparedStatement.class);
        var failed = mock(PreparedStatement.class);
        when(first.getUpdateCount()).thenReturn(500);
        when(failed.execute()).thenThrow(new java.sql.SQLException("synthetic failure"));
        when(connection.prepareStatement(anyString())).thenReturn(first, failed);
        var source = mock(DataSource.class);
        when(source.getConnection()).thenReturn(connection);
        var history = injectedDao(source);
        var failure = assertThrows(PushDAO.CleanupFailure.class, () -> history.purgeHistory(7));
        assertEquals(500, failure.getProgress().get("deletedCount"));
        verify(connection, times(1)).commit();
        verify(connection, times(1)).rollback();
        verify(first).close();
        verify(failed).close();
    }

    @Test void batchSqlScopesTenantStrictCutoffAndAccessibleManualDevices() {
        var config = new Configuration();
        config.addMapper(PushMessageMapper.class);
        String prefix = PushMessageMapper.class.getName() + ".";
        assertTrue(config.hasStatement(prefix + "deleteHistoryBatch"), "No tenant batch delete");
        String sql = config.getMappedStatement(prefix + "deleteHistoryBatch")
                .getBoundSql(Map.of("customerId", 10, "cutoff", 123L, "limit", 500)).getSql();
        assertTrue(sql.contains("customerId"));
        assertTrue(sql.contains("ts <"));
        assertTrue(sql.contains("LIMIT"));
        assertFalse(sql.contains("plugin_push_schedule"));
        String manual = config.getMappedStatement(prefix + "deleteAccessibleHistoryBatch")
                .getBoundSql(Map.of("customerId", 10, "cutoff", 123L, "limit", 500, "userId", 42)).getSql();
        assertTrue(manual.contains("allDevicesAvailable"));
        assertTrue(manual.contains("userDeviceGroupsAccess"));
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "HMDM_TEST_PG_URL", matches = "jdbc:postgresql:.*")
    void postgresMigrationDefaultsConstraintAndRerunPreserveHistoryAndSavedPolicy() throws Exception {
        try (var connection = DriverManager.getConnection(System.getenv("HMDM_TEST_PG_URL"));
             var sql = connection.createStatement();
             var files = new ClassLoaderResourceAccessor()) {
            sql.execute("CREATE TEMP TABLE customers(id int PRIMARY KEY); INSERT INTO customers VALUES (10),(20); SET search_path TO pg_temp");
            var database = new PostgresDatabase();
            database.setConnection(new JdbcConnection(connection));
            String schema = text(sql, "SELECT nspname FROM pg_namespace WHERE oid = pg_my_temp_schema()");
            database.setDefaultSchemaName(schema);
            database.setLiquibaseSchemaName(schema);
            String path = "liquibase/push.changelog.xml";
            var parsed = ChangeLogParserFactory.getInstance().getParser(path, files)
                    .parse(path, new ChangeLogParameters(database), files);
            var migration = parsed.getChangeSets().stream()
                    .filter(c -> c.getId().equals("plugin-push-2027.01.02-retention-settings")).findFirst().orElseThrow();
            var onlyRetention = new DatabaseChangeLog(path);
            onlyRetention.addChangeSet(migration);
            try (var liquibase = new Liquibase(onlyRetention, files, database)) {
                sql.execute("CREATE TEMP TABLE plugin_push_messages(id int, customerId int, ts bigint); INSERT INTO plugin_push_messages VALUES (1,10,1)");
                liquibase.update(new Contexts("common"), new LabelExpression());
                connection.setAutoCommit(true);
                assertEquals("0", text(sql, "SELECT count(*) FROM plugin_push_settings"));
                sql.execute("INSERT INTO plugin_push_settings(customerId) VALUES (10)");
                assertEquals("false:null", text(sql, "SELECT autoCleanup::text || ':' || coalesce(retentionDays::text,'null') FROM plugin_push_settings"));
                assertThrows(java.sql.SQLException.class,
                        () -> sql.execute("UPDATE plugin_push_settings SET autoCleanup=true, retentionDays=0"));
                assertThrows(java.sql.SQLException.class,
                        () -> sql.execute("UPDATE plugin_push_settings SET autoCleanup=true, retentionDays=null"));
                var history = transactionalDao(connection, new AtomicInteger(), new AtomicInteger());
                var saved = settings(true, 7);
                saved.setCustomerId(20);
                history.saveRetentionSettings(saved);
                assertTrue(history.getRetentionSettings().isAutoCleanup());
                assertFalse(history.getRetentionSettings(20).isAutoCleanup());
                liquibase.update(new Contexts("common"), new LabelExpression());
                assertEquals("true:7", text(sql, "SELECT autoCleanup::text || ':' || retentionDays::text FROM plugin_push_settings"));
                assertEquals("1", text(sql, "SELECT count(*) FROM plugin_push_messages"));
            }
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "HMDM_TEST_PG_URL", matches = "jdbc:postgresql:.*")
    void postgresFiveHundredRowBatchCommitsAndPreservesCutoffOtherTenantsQueuesAndSchedules() throws Exception {
        try (var connection = DriverManager.getConnection(System.getenv("HMDM_TEST_PG_URL"));
             var sql = connection.createStatement()) {
            createHistoryFixture(sql);
            sql.execute("""
                    INSERT INTO plugin_push_messages SELECT n,10,1,55 FROM generate_series(1,501) n;
                    INSERT INTO plugin_push_messages VALUES (502,10,123,55),(503,20,1,56),(504,10,124,55);
                    """);
            var commits = new AtomicInteger();
            var history = transactionalDao(connection, commits, new AtomicInteger());
            SecurityContext.release();
            assertEquals(500, history.deleteHistoryBatch(10, 123, 500));
            assertEquals(1, commits.get());
            assertEquals("1", text(sql, "SELECT count(*) FROM plugin_push_messages WHERE customerId=10 AND ts<123"));
            assertEquals("3", text(sql, "SELECT count(*) FROM plugin_push_messages WHERE id IN (502,503,504)"));
            assertEquals("1", text(sql, "SELECT count(*) FROM pendingpushes"));
            assertEquals("1", text(sql, "SELECT count(*) FROM pushmessages"));
            assertEquals("1", text(sql, "SELECT count(*) FROM plugin_push_schedule"));
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "HMDM_TEST_PG_URL", matches = "jdbc:postgresql:.*")
    void postgresRestrictedManualScopeAndLaterBatchRollbackRetainCommittedProgress() throws Exception {
        try (var connection = DriverManager.getConnection(System.getenv("HMDM_TEST_PG_URL"));
             var sql = connection.createStatement()) {
            createHistoryFixture(sql);
            sql.execute("""
                    UPDATE users SET allDevicesAvailable=false;
                    INSERT INTO groups VALUES(8,10),(9,20);
                    INSERT INTO userDeviceGroupsAccess VALUES(42,8),(42,9);
                    INSERT INTO deviceGroups VALUES(55,8),(56,9);
                    INSERT INTO plugin_push_messages VALUES(1,10,1,55),(2,10,1,56),(3,20,1,56);
                    """);
            var commits = new AtomicInteger();
            var rollbacks = new AtomicInteger();
            var history = transactionalDao(connection, commits, rollbacks);
            user.setAllDevicesAvailable(false);
            assertEquals(Map.of("deletedCount", 1, "limitReached", false), history.purgeHistory(7));
            assertEquals("2", text(sql, "SELECT count(*) FROM plugin_push_messages"));
            sql.execute("""
                    UPDATE users SET allDevicesAvailable=true;
                    TRUNCATE plugin_push_messages;
                    INSERT INTO plugin_push_messages SELECT n,10,1,55 FROM generate_series(1,1000) n;
                    CREATE FUNCTION pg_temp.reject_later_delete() RETURNS trigger LANGUAGE plpgsql AS $$
                    BEGIN IF OLD.id > 500 THEN RAISE EXCEPTION 'synthetic second batch failure'; END IF; RETURN OLD; END $$;
                    CREATE TRIGGER reject_later_delete BEFORE DELETE ON plugin_push_messages
                    FOR EACH ROW EXECUTE FUNCTION pg_temp.reject_later_delete();
                    """);
            commits.set(0); rollbacks.set(0);
            var failure = assertThrows(PushDAO.CleanupFailure.class, () -> history.purgeHistory(7));
            assertEquals(500, failure.getProgress().get("deletedCount"));
            assertEquals("500", text(sql, "SELECT count(*) FROM plugin_push_messages"));
            assertEquals(1, commits.get());
            assertEquals(1, rollbacks.get());
        }
    }

    private static void createHistoryFixture(Statement sql) throws Exception {
        sql.execute("""
                CREATE TEMP TABLE plugin_push_messages(id int PRIMARY KEY, customerId int, ts bigint, deviceId int);
                CREATE TEMP TABLE users(id int, allDevicesAvailable boolean);
                CREATE TEMP TABLE groups(id int, customerId int);
                CREATE TEMP TABLE deviceGroups(deviceId int, groupId int);
                CREATE TEMP TABLE userDeviceGroupsAccess(userId int, groupId int);
                CREATE TEMP TABLE pendingpushes(id int);
                CREATE TEMP TABLE pushmessages(id int);
                CREATE TEMP TABLE plugin_push_schedule(id int);
                INSERT INTO users VALUES(42,true);
                INSERT INTO pendingpushes VALUES(1);
                INSERT INTO pushmessages VALUES(1);
                INSERT INTO plugin_push_schedule VALUES(1);
                """);
    }

    /** Reuse one physical connection so every Guice/MyBatis transaction sees the same session-local fixtures. */
    private static PushDAO transactionalDao(Connection physical, AtomicInteger commits, AtomicInteger rollbacks) throws Exception {
        var handle = (Connection) Proxy.newProxyInstance(PushRetentionTest.class.getClassLoader(), new Class[]{Connection.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("close")) return null;
                    try {
                        var result = method.invoke(physical, args);
                        if (method.getName().equals("commit")) commits.incrementAndGet();
                        if (method.getName().equals("rollback")) rollbacks.incrementAndGet();
                        return result;
                    } catch (InvocationTargetException e) { throw e.getCause(); }
                });
        var source = mock(DataSource.class);
        when(source.getConnection()).thenReturn(handle);
        return injectedDao(source);
    }

    private static PushDAO injectedDao(DataSource source) {
        return Guice.createInjector(new MyBatisModule() {
            @Override protected void initialize() {
                environmentId("disposable-push-test");
                bindDataSourceProvider((com.google.inject.Provider<DataSource>) () -> source);
                bindTransactionFactoryType(JdbcTransactionFactory.class);
                addMapperClass(PushMessageMapper.class);
            }
        }).getInstance(PushDAO.class);
    }

    private static String text(Statement sql, String query) throws Exception {
        try (var result = sql.executeQuery(query)) { assertTrue(result.next()); return result.getString(1); }
    }
}
