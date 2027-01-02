package com.hmdm.persistence;

import com.hmdm.persistence.mapper.ConfigurationMapper;
import com.hmdm.persistence.mapper.ConfigurationFileMapper;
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
        config.addMapper(ConfigurationFileMapper.class);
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
    void devicePageKeepsSelectedAndLatestVersionsSeparateAndScopesFiles() throws Exception {
        try (var conn = DriverManager.getConnection(System.getenv("HMDM_TEST_PG_URL"));
             var session = new SqlSessionFactoryBuilder().build(mappings()).openSession(conn);
             var sql = conn.createStatement()) {
            sql.execute("""
                    CREATE TEMP TABLE configurations(id int, customerId int, name text, permissive boolean,
                        mainAppId int, eventReceivingComponent text, qrCodeKey text);
                    CREATE TEMP TABLE customers(id int, master boolean);
                    CREATE TEMP TABLE applications(id int, customerId int, name text, pkg text, type text, latestVersion int);
                    CREATE TEMP TABLE applicationVersions(id int, applicationId int, version text, url text, urlArm64 text, urlArmeabi text);
                    CREATE TEMP TABLE configurationApplications(id int, configurationId int, applicationVersionId int, action int);
                    CREATE TEMP TABLE configurationApplicationParameters(configurationId int, applicationId int, skipVersionCheck boolean);
                    CREATE TEMP TABLE configurationFiles(id int, configurationId int, fileId int, devicePath text, remove boolean);
                    CREATE TEMP TABLE uploadedFiles(id int, customerId int, uploadTime bigint, devicePath text);
                    INSERT INTO customers VALUES (1,false),(2,false),(3,true);
                    INSERT INTO configurations VALUES (1,1,'A',true,11,'receiver','key'),(2,1,'B',false,null,null,'hidden'),(3,2,'C',false,null,null,null);
                    INSERT INTO applications VALUES (5,1,'LOCAL','second','app',51),(1,1,'local','pkg','app',12),(2,2,'foreign','private','app',21),
                        (3,3,'common','shared','app',31),(4,3,'shadowed','pkg','app',41);
                    INSERT INTO applicationVersions VALUES (51,5,'5',null,null,null),(12,1,'2','latest',null,null),(11,1,'1',null,'split','arm32'),
                        (21,2,'3',null,null,null),(31,3,'4',null,null,null),(41,4,'2',null,null,null);
                    INSERT INTO configurationApplications VALUES (1,1,11,1);
                    INSERT INTO configurationApplicationParameters VALUES (1,1,true);
                    INSERT INTO uploadedFiles VALUES (10,1,123,'path'),(20,2,456,'other');
                    INSERT INTO configurationFiles VALUES (1,1,10,'override',false),(2,2,10,null,true),(3,3,20,null,false);
                    """);
            var ids = new Integer[]{1, 2, 3};
            var configs = session.getMapper(ConfigurationMapper.class).devicePageConfigurations(1, ids);
            assertEquals(java.util.Set.of(1, 2), configs.keySet());
            var first = configs.get(1);
            assertEquals("key", first.getQrCodeKey());
            assertNull(configs.get(2).getQrCodeKey());
            assertEquals(List.of("3:4", "1:1", "1:2", "5:5"), first.getApplications().stream()
                    .map(a -> a.getId() + ":" + a.getVersion()).toList());
            var selected = first.getApplications().stream().filter(a -> a.isSelected()).findFirst().orElseThrow();
            assertEquals("1", selected.getVersion());
            assertEquals("split", selected.getUrlArm64());
            assertEquals("arm32", selected.getUrlArmeabi());
            assertTrue(selected.isSkipVersion());
            assertEquals(1, selected.getAction());
            assertEquals(List.of("common", "local", "LOCAL"), configs.get(2).getApplications().stream()
                    .map(a -> a.getName()).toList());
            var files = session.getMapper(ConfigurationFileMapper.class).devicePageFiles(1, ids);
            assertEquals(2, files.size());
            assertEquals("override", files.getFirst().getDevicePath());
            assertEquals(123L, files.getFirst().getLastUpdate());
            assertEquals("path", files.getLast().getDevicePath());
            assertTrue(files.getLast().isRemove());
        }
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
