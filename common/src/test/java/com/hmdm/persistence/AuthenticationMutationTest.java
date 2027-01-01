package com.hmdm.persistence;

import com.hmdm.persistence.domain.User;
import com.hmdm.persistence.mapper.UserMapper;
import java.util.List;
import java.util.Map;
import java.sql.DriverManager;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AuthenticationMutationTest {
    @Test
    void selfServicePasswordSqlMatchesGenerationWithoutWritingEnrollment() {
        var bound = mappings().getMappedStatement(UserMapper.class.getName() + ".changeOwnPassword")
                .getBoundSql(Map.of("expected", new User(), "newPasswordHash", "new", "newAuthToken", "token"));
        String sql = bound.getSql().replaceAll("\\s+", " ").toLowerCase();
        assertFalse(sql.contains("twofactor"));
        assertEquals(List.of("newPasswordHash", "newAuthToken", "expected.id", "expected.customerId",
                        "expected.password", "expected.authToken", "expected.authData", "expected.passwordReset",
                        "expected.passwordResetToken", "expected.passwordResetTime"),
                bound.getParameterMappings().stream().map(p -> p.getProperty()).toList());
        assertEquals(6, sql.split("is not distinct from", -1).length - 1);
    }

    @Test
    void successfulSelfServicePasswordChangeKeepsEnrollmentAndRejectsAnotherAccount() {
        User user = account();
        user.setAuthToken("generation");
        user.setTwoFactorSecret("enrollment");
        user.setTwoFactorAccepted(true);
        UserMapper mapper = mock(UserMapper.class);
        when(mapper.changeOwnPassword(user, "new-hash", "new-token")).thenReturn(1);
        var users = new UserDAO(mapper, 2);
        com.hmdm.security.SecurityContext.callAs(user, () -> {
            assertTrue(users.changeOwnPassword(user, "new-hash", "new-token"));
            assertEquals("new-token", user.getAuthToken());
            assertEquals("enrollment", user.getTwoFactorSecret());
            assertTrue(user.isTwoFactorAccepted());
            User other = account();
            other.setId(99);
            assertThrows(com.hmdm.security.SecurityException.class,
                    () -> users.changeOwnPassword(other, "new-hash", "new-token"));
            return null;
        });
    }

    private static Configuration mappings() {
        var configuration = new Configuration();
        configuration.getTypeAliasRegistry().registerAliases("com.hmdm.persistence.domain");
        configuration.addMapper(UserMapper.class);
        return configuration;
    }

    @Test
    void tokenSqlBindsExpectedCredentialAndResetStateAndOnlyWritesToken() {
        var bound = mappings().getMappedStatement(UserMapper.class.getName() + ".initializeAuthToken")
                .getBoundSql(Map.of("expected", new User(), "token", "synthetic"));
        String sql = bound.getSql().replaceAll("\\s+", " ").trim().toLowerCase();
        assertEquals("update users set authtoken=?", sql.substring(0, sql.indexOf(" where")));
        assertEquals(List.of("token", "expected.id", "expected.customerId", "expected.password", "expected.authData",
                        "expected.passwordReset", "expected.passwordResetToken", "expected.passwordResetTime"),
                bound.getParameterMappings().stream().map(p -> p.getProperty()).toList());
        assertEquals(5, sql.split("is not distinct from", -1).length - 1);
        assertTrue(sql.contains("authtoken is null or authtoken = ''"));
    }

    @Test
    void tokenInitializationCannotUndoPasswordReset() {
        User expected = account();
        User reset = account();
        reset.setPassword("administrator-password");
        reset.setPasswordReset(true);
        reset.setPasswordResetToken("administrator-reset");
        UserMapper mapper = mock(UserMapper.class);
        when(mapper.initializeAuthToken(same(expected), anyString())).thenAnswer(inv -> {
            assertEquals("original-password", expected.getPassword());
            assertNull(expected.getAuthToken(), "Expected state must not be changed before SQL comparison");
            return 0;
        });
        when(mapper.findFullById(7)).thenReturn(reset);
        assertNull(dao(mapper).ensureAuthToken(expected));
        assertEquals("administrator-password", reset.getPassword());
        assertEquals("administrator-reset", reset.getPasswordResetToken());
        assertNull(reset.getAuthToken());
        verify(mapper, never()).setNewPassword(any());
        verify(mapper, never()).updatePassword(any());
    }

    @Test
    void concurrentInitializersUseWinningToken() {
        AtomicReference<String> winning = new AtomicReference<>();
        UserMapper mapper = mock(UserMapper.class);
        when(mapper.initializeAuthToken(any(), anyString())).thenAnswer(inv ->
                winning.compareAndSet(null, inv.getArgument(1)) ? 1 : 0);
        when(mapper.findFullById(7)).thenAnswer(inv -> {
            User current = account();
            current.setAuthToken(winning.get());
            return current;
        });
        User expectedA = account();
        User expectedB = account();
        UnsecureDAO dao = dao(mapper);
        User first = dao.ensureAuthToken(expectedA);
        User second = dao.ensureAuthToken(expectedB);
        assertNotNull(first);
        assertFalse(first.getAuthToken().isEmpty());
        assertEquals(first.getAuthToken(), second.getAuthToken());
        assertNull(expectedA.getAuthToken());
        assertNull(expectedB.getAuthToken());
    }

    @Test
    void reloadWinnerRejectsEveryChangedCredentialResetOrOwnershipField() {
        for (String field : List.of("password", "authData", "passwordReset", "passwordResetToken",
                "passwordResetTime", "customerId", "id", "missing", "emptyToken")) {
            User expected = account();
            User current = account();
            current.setAuthToken("concurrent-winner");
            switch (field) {
                case "password" -> current.setPassword("replacement");
                case "authData" -> current.setAuthData("replacement");
                case "passwordReset" -> current.setPasswordReset(true);
                case "passwordResetToken" -> current.setPasswordResetToken("replacement");
                case "passwordResetTime" -> current.setPasswordResetTime(100L);
                case "customerId" -> current.setCustomerId(20);
                case "id" -> current.setId(8);
                case "emptyToken" -> current.setAuthToken("");
                case "missing" -> current = null;
            }
            UserMapper mapper = mock(UserMapper.class);
            when(mapper.findFullById(7)).thenReturn(current);
            assertNull(dao(mapper).ensureAuthToken(expected), field);
        }
    }

    @Test
    void existingTokenStillRequiresCurrentCredentialsAndReturnsReloadedPermissions() {
        User expected = account();
        expected.setAuthToken("existing");
        User current = account();
        current.setAuthToken("existing");
        current.setAllDevicesAvailable(false);
        UserMapper mapper = mock(UserMapper.class);
        when(mapper.findFullById(7)).thenReturn(current);
        assertSame(current, dao(mapper).ensureAuthToken(expected));
        assertFalse(current.isAllDevicesAvailable());
        current.setPassword("replaced");
        assertNull(dao(mapper).ensureAuthToken(expected));
        verify(mapper, never()).initializeAuthToken(any(), any());
    }

    @Test
    void contactSqlWritesOnlyContactFieldsAndConstrainsOwnership() {
        var bound = mappings().getMappedStatement(UserMapper.class.getName() + ".updateContactDetails")
                .getBoundSql(new User());
        assertEquals("update users set name = ?, email = ? where id = ? and customerid = ?",
                bound.getSql().replaceAll("\\s+", " ").trim().toLowerCase());
        assertEquals(List.of("name", "email", "id", "customerId"), bound.getParameterMappings().stream()
                .map(p -> p.getProperty()).toList());
        var full = mappings().getMappedStatement(UserMapper.class.getName() + ".findFullById");
        assertTrue(full.getResultMaps().getFirst().getResultMappings().stream()
                .anyMatch(mapping -> "password".equals(mapping.getProperty())));
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "HMDM_TEST_PG_URL", matches = "jdbc:postgresql:.*")
    void postgresDaoPreservesResetAndReloadsWinningInitializer() throws Exception {
        try (var connection = DriverManager.getConnection(System.getenv("HMDM_TEST_PG_URL"));
             var session = new SqlSessionFactoryBuilder().build(mappings()).openSession(connection);
             var sql = connection.createStatement()) {
            sql.execute("""
                    CREATE TEMP TABLE customers(id int, master boolean);
                    CREATE TEMP TABLE users(id int, customerId int, userRoleId int, name text, login text, email text,
                        password text, authToken text, authData text, passwordReset boolean,
                        passwordResetToken text, passwordResetTime bigint, twoFactorSecret text, twoFactorAccepted boolean);
                    CREATE TEMP TABLE userRoles(id int, name text, superadmin boolean);
                    CREATE TEMP TABLE userRolePermissions(roleId int, permissionId int);
                    CREATE TEMP TABLE permissions(id int, name text, superadmin boolean);
                    CREATE TEMP TABLE groups(id int, customerId int, name text);
                    CREATE TEMP TABLE configurations(id int, customerId int, name text);
                    CREATE TEMP TABLE userDeviceGroupsAccess(userId int, groupId int);
                    CREATE TEMP TABLE userConfigurationAccess(userId int, configurationId int);
                    INSERT INTO customers VALUES (10,false);
                    INSERT INTO userRoles VALUES (2,'orgadmin',false);
                    INSERT INTO users(id,customerId,userRoleId,password,passwordReset) VALUES (7,10,2,'original-password',false);
                    """);
            UserMapper real = session.getMapper(UserMapper.class);
            User expected = real.findFullById(7);
            // Real SQL interleaved after the DAO snapshot and before its conditional mutation.
            UserMapper interleaved = spy(real);
            doAnswer(inv -> {
                sql.execute("UPDATE users SET password='administrator-password', passwordReset=true, passwordResetToken='administrator-reset'");
                return real.initializeAuthToken(inv.getArgument(0), inv.getArgument(1));
            }).when(interleaved).initializeAuthToken(any(), any());
            assertNull(dao(interleaved).ensureAuthToken(expected));
            session.clearCache();
            User reset = real.findFullById(7);
            assertEquals("administrator-password", reset.getPassword());
            assertTrue(reset.isPasswordReset());
            assertEquals("administrator-reset", reset.getPasswordResetToken());
            assertNull(reset.getAuthToken());

            sql.execute("UPDATE users SET password='original-password', passwordReset=false, passwordResetToken=null, authToken=''");
            session.clearCache();
            User firstSnapshot = real.findFullById(7);
            session.clearCache();
            User secondSnapshot = real.findFullById(7);
            User first = dao(real).ensureAuthToken(firstSnapshot);
            User second = dao(real).ensureAuthToken(secondSnapshot);
            assertNotNull(first);
            assertFalse(first.getAuthToken().isEmpty());
            assertEquals(first.getAuthToken(), second.getAuthToken());
            assertNull(real.findById(7).getPassword());

            User wrongOwner = account();
            wrongOwner.setCustomerId(20);
            assertEquals(0, real.initializeAuthToken(wrongOwner, "not-persisted"));
            assertEquals(0, real.updateContactDetails(wrongOwner));

            sql.execute("UPDATE users SET authToken='generation', twoFactorSecret=null, twoFactorAccepted=false, name='contact', email='contact@example.test'");
            session.clearCache();
            User enrollmentA = real.findById(7);
            session.clearCache();
            User enrollmentB = real.findById(7);
            User enrolled = dao(real).initializeTwoFactorSecret(enrollmentA, "winner");
            assertEquals("winner", enrolled.getTwoFactorSecret());
            assertEquals("winner", dao(real).initializeTwoFactorSecret(enrollmentB, "loser").getTwoFactorSecret());
            sql.execute("UPDATE users SET authToken='reset', passwordReset=true, twoFactorSecret=null");
            assertNull(dao(real).acceptTwoFactor(enrolled));

            sql.execute("UPDATE users SET authToken='generation', passwordReset=false, twoFactorSecret='kept', twoFactorAccepted=true");
            session.clearCache();
            User issueA = real.findFullById(7);
            session.clearCache();
            User issueB = real.findFullById(7);
            long now = 200_000_000L;
            assertTrue(dao(real).issuePasswordRecoveryToken(issueA, "recovery", now));
            assertFalse(dao(real).issuePasswordRecoveryToken(issueB, "loser", now));
            assertFalse(dao(real).issuePasswordRecoveryToken(issueA, "too-soon", now+59_999));
            assertTrue(dao(real).issuePasswordRecoveryToken(issueA, "resend", now+60_000));
            session.clearCache();
            User consumeA = real.findById(7);
            session.clearCache();
            User consumeB = real.findById(7);
            assertTrue(dao(real).consumePasswordResetToken(consumeA,"new-password","new-auth",now+60_001));
            assertFalse(dao(real).consumePasswordResetToken(consumeB,"loser-password","loser-auth",now+60_001));
            User consumed = real.findFullById(7);
            assertEquals("new-password",consumed.getPassword());
            assertEquals("kept",consumed.getTwoFactorSecret());
            assertTrue(consumed.isTwoFactorAccepted());
            assertEquals("contact",consumed.getName());
            assertNull(consumed.getPasswordResetTime());
            assertEquals(2,consumed.getUserRole().getId());

            sql.execute("UPDATE users SET passwordResetToken='replaced', passwordResetTime=200000000, passwordReset=true");
            assertFalse(dao(real).consumePasswordResetToken(consumeB,"loser-password","loser-auth",now+60_001));
            session.clearCache();
            assertNull(dao(real).findValidPasswordResetUser("replaced",now+86_400_000));
            User admin = real.findFullById(7);
            admin.setPasswordResetToken("admin-link");
            real.updatePassword(admin);
            assertNull(real.findById(7).getPasswordResetTime());
            assertNotNull(dao(real).findValidPasswordResetUser("admin-link",now+172_800_000));
        }
    }

    @Test
    void mfaMutationsRejectResetGenerationAndReloadWinningEnrollment() {
        User expected = account(); expected.setAuthToken("generation");
        User current = account(); current.setAuthToken("generation"); current.setTwoFactorSecret("winner");
        UserMapper mapper = mock(UserMapper.class);
        when(mapper.findById(7)).thenReturn(current);
        UnsecureDAO dao = dao(mapper);
        assertSame(current, dao.initializeTwoFactorSecret(expected, "loser"));
        expected.setTwoFactorSecret("winner"); current.setTwoFactorAccepted(true);
        assertSame(current, dao.acceptTwoFactor(expected));
        current.setAuthToken("reset");
        assertNull(dao.acceptTwoFactor(expected));
        assertNull(dao.initializeTwoFactorSecret(expected, "loser"));
        current.setAuthToken("generation"); current.setTwoFactorSecret("replacement");
        assertNull(dao.acceptTwoFactor(expected));
        current.setTwoFactorSecret("winner"); current.setPasswordReset(true);
        assertNull(dao.acceptTwoFactor(expected));
    }

    @Test
    void mfaSqlOnlyChangesEnrollmentAndMatchesGeneration() {
        for (String method : List.of("initializeTwoFactorSecret", "acceptTwoFactor")) {
            String sql = mappings().getMappedStatement(UserMapper.class.getName()+"."+method)
                    .getBoundSql(Map.of("expected", account(), "secret", "synthetic"))
                    .getSql().replaceAll("\\s+", " ").toLowerCase();
            assertTrue(sql.contains("customerid="));
            assertTrue(sql.contains("authtoken=?"));
            assertTrue(sql.contains("passwordreset=false"));
            assertFalse(sql.substring(0,sql.indexOf(" where")).contains("password="));
        }
    }

    @Test
    void recoveryLifetimeHasOneExactBoundaryIncludingForcedReset() {
        long now = 200_000_000L;
        UserMapper mapper = mock(UserMapper.class);
        User u = account(); u.setPasswordResetToken("link");
        when(mapper.findByPasswordResetToken("link")).thenReturn(u);
        UnsecureDAO dao = dao(mapper);
        for (boolean forced : List.of(false,true)) {
            u.setPasswordReset(forced);
            u.setPasswordResetTime(now - 86_399_000L);
            assertSame(u,dao.findValidPasswordResetUser("link",now));
            for(long age : List.of(86_400_000L,172_800_000L)) {
                u.setPasswordResetTime(now-age);
                assertNull(dao.findValidPasswordResetUser("link",now));
            }
            u.setPasswordResetTime(null);
            assertEquals(forced,dao.findValidPasswordResetUser("link",now) != null);
        }
        assertNull(dao.findValidPasswordResetUser(" ",now));
    }

    @Test
    void recoverySqlAdmitsExactCooldownAndConsumesOnlyOneValidToken() {
        var config = mappings();
        var issue = config.getMappedStatement(UserMapper.class.getName()+".issuePasswordRecoveryToken")
                .getBoundSql(Map.of("expected",account(),"token","synthetic","now",200_000_000L));
        String sql = issue.getSql().replaceAll("\\s+"," ").toLowerCase();
        assertTrue(sql.contains("passwordresettime <= ? - 60000"));
        assertTrue(sql.contains("email is not distinct from ?"));
        var consume = config.getMappedStatement(UserMapper.class.getName()+".consumePasswordResetToken")
                .getBoundSql(Map.of("expected",account(),"newPasswordHash","hash","newAuthToken","new","now",200_000_000L));
        sql = consume.getSql().replaceAll("\\s+"," ").toLowerCase();
        assertTrue(sql.contains("passwordresettime > ? - 86400000"));
        assertTrue(sql.contains("passwordresettoken=?"));
        assertFalse(sql.substring(0,sql.indexOf(" where")).contains("twofactor"));
    }

    @Test
    void signupClaimIsAModifyingResultStatementWithExactTokenAndExpiry() {
        var config = mappings();
        config.addMapper(com.hmdm.persistence.mapper.PendingSignupMapper.class);
        var statement = config.getMappedStatement(com.hmdm.persistence.mapper.PendingSignupMapper.class.getName()+".consume");
        assertTrue(statement.isDirtySelect(), "DELETE RETURNING must commit through MyBatis");
        assertTrue(statement.isFlushCacheRequired());
        String sql = statement.getBoundSql(Map.of("token","synthetic","validAfter",1L)).getSql().toLowerCase();
        assertTrue(sql.contains("delete from pendingsignup"));
        assertTrue(sql.contains("signuptime >"));
        assertTrue(sql.contains("returning"));
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "HMDM_TEST_PG_URL", matches = "jdbc:postgresql:.*")
    void postgresSignupClaimCommitsAndCannotReplay() throws Exception {
        var config = mappings();
        config.addMapper(com.hmdm.persistence.mapper.PendingSignupMapper.class);
        try (var connection = DriverManager.getConnection(System.getenv("HMDM_TEST_PG_URL"))) {
            connection.setAutoCommit(false);
            try (var sql = connection.createStatement()) {
                sql.execute("CREATE TEMP TABLE pendingSignup(email text PRIMARY KEY, signupTime bigint, language text, token text UNIQUE)");
                sql.execute("INSERT INTO pendingSignup VALUES ('test@example.test', 1000, 'en', 'link')");
            }
            connection.commit();
            // Match AbstractPersistenceModule. Without an environment MyBatis delegates commits to a container.
            config.setEnvironment(new Environment("signup", new JdbcTransactionFactory(), mock(javax.sql.DataSource.class)));
            try (var session = new SqlSessionFactoryBuilder().build(config).openSession(connection)) {
                var dao = new PendingSignupDAO(session.getMapper(com.hmdm.persistence.mapper.PendingSignupMapper.class));
                assertNull(dao.consume("link",1000),"Exactly the TTL boundary expires");
                assertEquals("test@example.test",dao.consume("link",999).getEmail());
                session.commit();
                connection.rollback(); // An uncommitted claim would make the token usable again.
                assertNull(dao.consume("link",999));
            }
        }
    }

    private static User account() {
        User user = new User();
        user.setId(7);
        user.setCustomerId(10);
        user.setPassword("original-password");
        return user;
    }

    private static UnsecureDAO dao(UserMapper mapper) {
        return new UnsecureDAO(null, mapper, null, null, null, null, null, null,
                null, null, null, null, null, null, "unused", 2, "unused");
    }
}
