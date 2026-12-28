package com.hmdm.persistence;

import com.hmdm.persistence.mapper.ConfigurationMapper;
import com.hmdm.persistence.mapper.UserMapper;
import java.sql.DriverManager;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.junit.jupiter.api.Assertions.*;

class BatchAccessTest {
    private Configuration mappings() {
        var config = new Configuration();
        config.getTypeAliasRegistry().registerAliases("com.hmdm.persistence.domain");
        config.addMapper(UserMapper.class);
        config.addMapper(ConfigurationMapper.class);
        return config;
    }

    @Test
    void listsDoNotRunNestedQueriesPerUser() {
        var config = mappings();
        for (String name : List.of("listUsers", "listUsersWithOldPassword")) {
            var statement = config.getMappedStatement(UserMapper.class.getName() + "." + name);
            assertFalse(statement.getResultMaps().getFirst().hasNestedQueries());
        }
        var query = config.getMappedStatement(UserMapper.class.getName() + ".findMemberships")
                .getBoundSql(Map.of("ids", new Integer[]{1, 2}));
        assertEquals(2, query.getParameterMappings().size());
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "HMDM_TEST_PG_URL", matches = "jdbc:postgresql:.*")
    void listMembershipAndVersionOwnersAreTenantScoped() throws Exception {
        try (var conn = DriverManager.getConnection(System.getenv("HMDM_TEST_PG_URL"));
             var session = new SqlSessionFactoryBuilder().build(mappings()).openSession(conn);
             var sql = conn.createStatement()) {
            sql.execute("""
                    CREATE TEMP TABLE customers(id int, master boolean);
                    CREATE TEMP TABLE users(id int, customerId int, userRoleId int, name text, login text, email text, password text);
                    CREATE TEMP TABLE userRoles(id int, name text, superadmin boolean);
                    CREATE TEMP TABLE userRolePermissions(roleId int, permissionId int);
                    CREATE TEMP TABLE permissions(id int, name text, superadmin boolean);
                    CREATE TEMP TABLE groups(id int, customerId int, name text);
                    CREATE TEMP TABLE configurations(id int, customerId int, name text);
                    CREATE TEMP TABLE userDeviceGroupsAccess(userId int, groupId int);
                    CREATE TEMP TABLE userConfigurationAccess(userId int, configurationId int);
                    CREATE TEMP TABLE applications(id int, customerId int);
                    CREATE TEMP TABLE applicationVersions(id int, applicationId int);
                    INSERT INTO customers VALUES (1,false),(2,false),(3,true);
                    INSERT INTO users VALUES (7,1,1,'alice','a','a',repeat('a',32)),(8,1,1,'bob','b','b','b'),(9,2,1,'foreign','c','c','c');
                    INSERT INTO userRoles VALUES (1,'admin',false);
                    INSERT INTO permissions VALUES (1,'read',false),(2,'write',false);
                    INSERT INTO userRolePermissions VALUES (1,1),(1,2);
                    INSERT INTO groups VALUES (1,1,'local'),(2,2,'foreign');
                    INSERT INTO configurations VALUES (1,1,'local'),(2,2,'foreign');
                    INSERT INTO userDeviceGroupsAccess VALUES (7,1),(7,2);
                    INSERT INTO userConfigurationAccess VALUES (7,1),(7,2);
                    INSERT INTO applications VALUES (10,1),(20,2),(30,3);
                    INSERT INTO applicationVersions VALUES (11,10),(21,20),(31,30);
                    """);
            var mapper = session.getMapper(UserMapper.class);
            var users = mapper.findAll(1);
            assertEquals(2, users.size());
            var alice = mapper.findAllByFilter(1, "%alice%").getFirst();
            assertNull(alice.getPassword());
            assertEquals(2, alice.getUserRole().getPermissions().size());
            assertEquals(1, alice.getGroups().size());
            assertEquals("local", alice.getGroups().getFirst().getName());
            assertEquals(1, alice.getConfigurations().size());
            assertEquals("local", alice.getConfigurations().getFirst().getName());
            assertTrue(users.stream().filter(user -> user.getId() == 8).findFirst().orElseThrow().getGroups().isEmpty());
            assertEquals("a".repeat(32), mapper.findAllWithOldPassword().getFirst().getPassword());
            var owners = session.getMapper(ConfigurationMapper.class).accessibleVersionOwners(1, new Integer[]{11,21,31});
            assertEquals(2, owners.size());
            assertTrue(owners.contains(new ConfigurationMapper.VersionOwner(11,10)));
            assertTrue(owners.contains(new ConfigurationMapper.VersionOwner(31,30)));
        }
    }
}
