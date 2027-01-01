package com.hmdm.persistence;

import com.google.inject.Injector;
import com.hmdm.event.EventService;
import com.hmdm.persistence.domain.Device;
import com.hmdm.persistence.domain.User;
import com.hmdm.persistence.domain.UserRole;
import com.hmdm.persistence.mapper.ApplicationMapper;
import com.hmdm.persistence.mapper.ConfigurationFileMapper;
import com.hmdm.persistence.mapper.DeviceMapper;
import org.apache.ibatis.exceptions.TooManyResultsException;
import com.hmdm.rest.json.LookupItem;
import com.hmdm.security.SecurityContext;
import com.hmdm.security.SecurityException;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import java.sql.DriverManager;
import java.util.Set;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DeviceGroupAccessTest {
    private final DeviceMapper mapper = mock(DeviceMapper.class);
    private final DeviceDAO dao = new DeviceDAO(mapper, null, null, mock(Injector.class), mock(EventService.class), 4);

    @Test
    @EnabledIfEnvironmentVariable(named = "HMDM_TEST_PG_URL", matches = "jdbc:postgresql:.*")
    void duplicateGrantsCannotAuthorizeAnAdditionalConfiguration() throws Exception {
        var config = new Configuration();
        config.getTypeAliasRegistry().registerAliases("com.hmdm.persistence.domain");
        config.addMapper(ApplicationMapper.class);
        config.addMapper(ConfigurationFileMapper.class);
        try (var connection = DriverManager.getConnection(System.getenv("HMDM_TEST_PG_URL"));
             var session = new SqlSessionFactoryBuilder().build(config).openSession(connection);
             var statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TEMP TABLE users(id int, allConfigAvailable boolean);
                    CREATE TEMP TABLE configurations(id int, customerId int);
                    CREATE TEMP TABLE userConfigurationAccess(id int, userId int, configurationId int);
                    INSERT INTO users VALUES (42,false),(43,true);
                    INSERT INTO configurations VALUES (1,10),(2,10),(3,20);
                    INSERT INTO userConfigurationAccess VALUES (1,42,1),(2,42,1);
                    """);
            var apps = session.getMapper(ApplicationMapper.class);
            var files = session.getMapper(ConfigurationFileMapper.class);
            Integer[] ids = {1, 2};
            assertAll(
                    () -> assertEquals(1, apps.countAccessibleConfigurations(10, 42, ids)),
                    () -> assertEquals(1, files.countAccessibleConfigurations(10, 42, ids)),
                    () -> assertEquals(2, apps.countAccessibleConfigurations(10, 43, new Integer[]{1, 2, 3})));
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "HMDM_TEST_PG_URL", matches = "jdbc:postgresql:.*")
    void ambiguousIdentifiersFailClosedButUniqueDevicesKeepAllGroups() throws Exception {
        var config = new Configuration();
        config.getTypeAliasRegistry().registerAliases("com.hmdm.persistence.domain");
        config.addMapper(DeviceMapper.class);
        try (var connection = DriverManager.getConnection(System.getenv("HMDM_TEST_PG_URL"));
             var session = new SqlSessionFactoryBuilder().build(config).openSession(connection);
             var statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TEMP TABLE devices(id int, customerId int, number text, oldNumber text, imei text,
                        infojson jsonb, description text, lastUpdate bigint, configurationId int, info text,
                        phone text, custom1 text, custom2 text, custom3 text);
                    CREATE TEMP TABLE configurations(id int, name text);
                    CREATE TEMP TABLE groups(id int, customerId int, name text);
                    CREATE TEMP TABLE deviceGroups(deviceId int, groupId int);
                    INSERT INTO devices(id,customerId,number,oldNumber,imei,infojson) VALUES
                        (1,10,'unit','old','unique','{"serial":"shared"}'),
                        (2,20,'UNIT','old','other','{"serial":"shared"}');
                    INSERT INTO groups VALUES (1,10,'one'),(2,10,'two');
                    INSERT INTO deviceGroups VALUES (1,1),(1,2);
                    """);
            var devices = session.getMapper(DeviceMapper.class);
            assertAll(
                    () -> assertThrows(TooManyResultsException.class, () -> devices.getDeviceByOldNumber("old")),
                    () -> assertThrows(TooManyResultsException.class, () -> devices.getDeviceByImeiOrSerial("shared")),
                    () -> assertThrows(TooManyResultsException.class, () -> devices.getDeviceByNumberIgnoreCase("unit")),
                    () -> assertNull(devices.getDeviceByImeiOrSerial("missing")),
                    () -> assertEquals(2, devices.getDeviceByImeiOrSerial("unique").getGroups().size()));
        }
    }

    private Device edit(boolean restricted) {
        User user = new User();
        user.setId(42);
        user.setCustomerId(10);
        user.setUserRole(new UserRole());
        user.setAllDevicesAvailable(!restricted);
        SecurityContext.init(user);
        Device stored = new Device();
        stored.setId(7);
        stored.setCustomerId(10);
        stored.setGroups(List.of(new LookupItem(1, "visible"), new LookupItem(2, "preserved")));
        when(mapper.getDeviceById(7)).thenReturn(stored);
        when(mapper.isDeviceInUserGroups(42, 7)).thenReturn(true);
        Device submitted = new Device();
        submitted.setId(7);
        return submitted;
    }

    @AfterEach
    void releaseContext() {
        SecurityContext.release();
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "HMDM_TEST_PG_URL", matches = "jdbc:postgresql:.*")
    void bulkChangesRespectScopeAndPublishOnlyCompletedTargets() throws Exception {
        edit(true);
        var config = new Configuration();
        config.getTypeAliasRegistry().registerAliases("com.hmdm.persistence.domain");
        config.addMapper(DeviceMapper.class);
        try (var db = DriverManager.getConnection(System.getenv("HMDM_TEST_PG_URL"));
             var session = new SqlSessionFactoryBuilder().build(config).openSession(db);
             var sql = db.createStatement()) {
            sql.execute("""
                    CREATE TEMP TABLE devices(id int, customerId int, number text, oldNumber text, imei text,
                        description text, lastUpdate bigint, configurationId int, info text, phone text,
                        custom1 text, custom2 text, custom3 text);
                    CREATE TEMP TABLE configurations(id int, name text);
                    CREATE TEMP TABLE groups(id int, customerId int, name text);
                    CREATE TEMP TABLE deviceGroups(deviceId int, groupId int);
                    CREATE TEMP TABLE userDeviceGroupsAccess(userId int, groupId int);
                    INSERT INTO devices(id,customerId,number) VALUES (1,10,'one'),(2,10,'two'),(3,20,'foreign');
                    INSERT INTO groups VALUES (1,10,'one'),(2,10,'two'),(3,10,'three');
                    INSERT INTO deviceGroups VALUES (1,1),(1,2),(2,2);
                    INSERT INTO userDeviceGroupsAccess VALUES (42,1),(42,3);
                    """);
            var configs = mock(com.hmdm.persistence.mapper.ConfigurationMapper.class);
            var owned = new com.hmdm.persistence.domain.Configuration();
            owned.setCustomerId(10);
            when(configs.getConfigurationById(5)).thenReturn(owned);
            var events = mock(EventService.class);
            var devices = new DeviceDAO(session.getMapper(DeviceMapper.class), configs, null, mock(Injector.class), events, 4);
            var notified = new java.util.ArrayList<String>();
            assertThrows(SecurityException.class, () -> devices.updateDeviceConfigurations(List.of(1,99,2), 5, false,
                    d -> notified.add(d.getNumber())));
            assertEquals(List.of("one"), notified);
            verify(events).fireEvent(any());
            verify(configs).getConfigurationById(5);
            assertThrows(SecurityException.class, () -> devices.updateDeviceConfigurations(List.of(3), 5, false, d -> fail()));
            assertThrows(SecurityException.class, () -> devices.updateDeviceConfigurations(List.of(1), 6, false, d -> fail()));
            sql.execute("UPDATE devices SET lastUpdate = 42 WHERE id = 1");
            assertNull(devices.updateDeviceConfigurations(List.of(1), 5, true, d -> fail()));
            verifyNoMoreInteractions(events);
            var group = List.of(new LookupItem(3, "three"));
            assertNotNull(devices.changeDeviceGroups(1, group, true));
            assertNull(devices.changeDeviceGroups(1, group, true));
            assertNotNull(devices.changeDeviceGroups(1, List.of(new LookupItem(1, "one")), false));
            assertThrows(SecurityException.class, () -> devices.changeDeviceGroups(1, List.of(new LookupItem(2, "two")), false));
            assertEquals(Set.of(2,3), devices.getDeviceById(1).getGroups().stream().map(LookupItem::getId).collect(java.util.stream.Collectors.toSet()));
            try (var result = sql.executeQuery("SELECT id FROM devices WHERE configurationId = 5")) {
                assertTrue(result.next());
                assertEquals(1, result.getInt(1));
                assertFalse(result.next());
            }
        }
    }

    @Test
    void checksOnlyTheRequestedGroupForPluginTargets() {
        edit(true);
        var groups = new GroupDAO(mapper);
        when(mapper.groupAccess(10, 42, new Integer[]{1})).thenReturn(List.of(new DeviceMapper.GroupAccess(1, true)));
        when(mapper.groupAccess(10, 42, new Integer[]{2})).thenReturn(List.of(new DeviceMapper.GroupAccess(2, false)));
        assertTrue(groups.canAccessGroup(1));
        assertFalse(groups.canAccessGroup(2));
        assertFalse(groups.canAccessGroup(3));
        assertFalse(groups.canAccessGroup(-1));
        edit(false);
        when(mapper.groupAccess(10, null, new Integer[]{2})).thenReturn(List.of(new DeviceMapper.GroupAccess(2, true)));
        assertTrue(groups.canAccessGroup(2));
    }

    @Test
    void rejectsMissingGroupIdsBeforeLookup() {
        Device device = edit(true);
        for (LookupItem invalid : java.util.Arrays.asList(null, new LookupItem(), new LookupItem(-1, "invalid"))) {
            device.setGroups(java.util.Collections.singletonList(invalid));
            assertThrows(SecurityException.class, () -> dao.updateDevice(device));
        }
        verify(mapper, never()).groupAccess(anyInt(), any(), any());
        verify(mapper, never()).updateDevice(any());
    }

    @Test
    void groupQueryBindsCustomerAndSubmittedIdsAndChecksUserAccess() {
        var config = new Configuration();
        config.getTypeAliasRegistry().registerAliases("com.hmdm.persistence.domain");
        config.addMapper(DeviceMapper.class);
        var bound = config.getMappedStatement(DeviceMapper.class.getName() + ".groupAccess")
                .getBoundSql(java.util.Map.of("customerId", 10, "userId", 42, "ids", new Integer[]{1, 2}));
        String sql = bound.getSql().replaceAll("\\s+", " ");
        assertTrue(sql.contains("WHERE g.customerId = ? AND g.id = ANY(?)"), sql);
        assertTrue(sql.contains("a.groupId = g.id AND a.userId = ?"), sql);
        var ids = bound.getParameterMappings().getLast();
        assertEquals("ids", ids.getProperty());
        assertInstanceOf(org.apache.ibatis.type.ArrayTypeHandler.class, ids.getTypeHandler());
    }

    @Test
    void restrictedEditBatchesAndDeduplicatesWithoutReinsertingHiddenMemberships() {
        Device device = edit(true);
        device.setGroups(List.of(new LookupItem(1, "visible"), new LookupItem(2, "hidden"),
                new LookupItem(1, "duplicate")));
        when(mapper.groupAccess(10, 42, new Integer[]{1, 2})).thenReturn(List.of(
                new DeviceMapper.GroupAccess(1, true), new DeviceMapper.GroupAccess(2, false)));
        dao.updateDevice(device);
        verify(mapper).groupAccess(10, 42, new Integer[]{1, 2});
        verify(mapper).removeDeviceGroupsByDeviceId(42, 10, 7);
        verify(mapper).insertDeviceGroups(7, List.of(1));
    }

    @Test
    void restrictedEditRejectsNewInaccessibleMembershipBeforeWriting() {
        Device device = edit(true);
        device.setGroups(List.of(new LookupItem(3, "hidden")));
        when(mapper.groupAccess(10, 42, new Integer[]{3})).thenReturn(List.of(new DeviceMapper.GroupAccess(3, false)));
        assertThrows(SecurityException.class, () -> dao.updateDevice(device));
        verify(mapper, never()).updateDevice(any());
    }

    @Test
    void unrestrictedEditStillRejectsForeignOrMissingGroups() {
        Device device = edit(false);
        device.setGroups(List.of(new LookupItem(99, "foreign")));
        assertThrows(SecurityException.class, () -> dao.updateDevice(device));
        verify(mapper).groupAccess(10, null, new Integer[]{99});
        verify(mapper, never()).updateDevice(any());
    }

    @Test
    void pushTargetsRejectBothMissingAndCustomerOnlyContexts() {
        SecurityContext.release();
        assertAnonymousPushRejected();
        SecurityContext.init(10);
        assertAnonymousPushRejected();
        verifyNoInteractions(mapper);
    }

    private void assertAnonymousPushRejected() {
        assertAll(
                () -> assertThrows(SecurityException.class, () -> dao.forEachPushTarget(null, null, d -> fail())),
                () -> assertThrows(SecurityException.class, () -> dao.forEachConfigurationPushTarget(1, d -> fail())));
    }

    @Test
    void pushTargetsResumeAfterTheLastIdInEachPage() {
        edit(true);
        var targets = java.util.stream.IntStream.rangeClosed(1, 501).mapToObj(i -> {
            var target = new Device();
            target.setId(i * 2);
            return target;
        }).toList();
        when(mapper.getPushTargets(10, 42, 3, null, 0, 500)).thenReturn(targets.subList(0, 500));
        when(mapper.getPushTargets(10, 42, 3, null, 1000, 500)).thenReturn(targets.subList(500, 501));
        var sent = new java.util.ArrayList<Device>();
        dao.forEachPushTarget(3, null, sent::add);
        assertEquals(targets, sent);
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "HMDM_TEST_PG_URL", matches = "jdbc:postgresql:.*")
    void pushTargetsRequireAccessToTheRequestedGroupAndCustomer() throws Exception {
        var config = new Configuration();
        config.getTypeAliasRegistry().registerAliases("com.hmdm.persistence.domain");
        config.addMapper(DeviceMapper.class);
        try (var connection = DriverManager.getConnection(System.getenv("HMDM_TEST_PG_URL"));
             var session = new SqlSessionFactoryBuilder().build(config).openSession(connection);
             var statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TEMP TABLE users(id int, customerId int, allDevicesAvailable boolean);
                    CREATE TEMP TABLE devices(id int, customerId int, number text, oldNumber text, configurationId int);
                    CREATE TEMP TABLE configurations(id int, customerId int);
                    CREATE TEMP TABLE groups(id int, customerId int);
                    CREATE TEMP TABLE deviceGroups(deviceId int, groupId int);
                    CREATE TEMP TABLE userDeviceGroupsAccess(groupId int, userId int);
                    INSERT INTO users VALUES (42,10,false),(43,10,true),(44,20,true);
                    INSERT INTO configurations VALUES (1,10),(2,20);
                    INSERT INTO devices VALUES (1,10,'one','old',1),(2,10,'two',null,1),
                        (3,20,'foreign',null,2),(4,10,'four',null,2);
                    INSERT INTO groups VALUES (1,10),(2,10),(3,20);
                    INSERT INTO deviceGroups VALUES (1,1),(1,2),(2,2),(3,1),(4,3);
                    INSERT INTO userDeviceGroupsAccess VALUES (1,42),(3,42);
                    """);
            var mapper = session.getMapper(DeviceMapper.class);
            assertTrue(mapper.isDeviceInUserGroups(42, 1));
            assertFalse(mapper.isDeviceInUserGroups(42, 4));
            assertEquals(List.of(1, 2), mapper.getPushTargetsForGroups(10, 43, new Integer[]{1, 2}, null, 0, 500)
                    .stream().map(Device::getId).toList());
            assertEquals(List.of(1), mapper.getPushTargetsForGroups(10, 42, new Integer[]{1, 2}, null, 0, 500)
                    .stream().map(Device::getId).toList());
            assertTrue(mapper.getPushTargetsForGroups(10, 43, new Integer[0], null, 0, 500).isEmpty());
            assertEquals(List.of(1, 2), mapper.getPushTargetsForScopes(10, 43, new Integer[]{1, 2},
                    new Integer[]{1, 2}, 0, 500).stream().map(Device::getId).toList());
            assertEquals(List.of(1), mapper.getPushTargetsForScopes(10, 42, new Integer[]{2},
                    new Integer[]{1, 2}, 0, 500).stream().map(Device::getId).toList());
            var visible = mapper.getPushTargets(10, 42, null, null, 0, 500);
            assertEquals(List.of(1), visible.stream().map(Device::getId).toList());
            assertEquals("old", visible.getFirst().getOldNumber());
            assertTrue(mapper.getPushTargets(10, 42, 2, null, 0, 500).isEmpty());
            assertTrue(mapper.getPushTargets(10, 44, null, null, 0, 500).isEmpty());
            assertEquals(1, mapper.getPushTargets(10, 42, null, 1, 0, 500).size());
            assertEquals(List.of(1, 2), mapper.getPushTargets(10, 43, 1, 1, 0, 500).stream().map(Device::getId).toList());
            assertEquals(List.of(1), mapper.getPushTargets(10, 42, 2, 1, 0, 500).stream().map(Device::getId).toList());
            assertEquals(2, mapper.getPushTargets(10, 43, 2, null, 0, 500).size());
            assertEquals(3, mapper.getPushTargets(10, 43, null, null, 0, 500).size());
            assertEquals(2, mapper.getPushTargets(10, null, 2, null, 0, 500).size());
            assertTrue(mapper.getPushTargets(10, null, 3, null, 0, 500).isEmpty());
            assertTrue(mapper.getPushTargets(10, null, null, 2, 0, 500).isEmpty());
            assertEquals(2, mapper.getPushTargets(10, null, null, null, 1, 1).getFirst().getId());
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "HMDM_TEST_PG_URL", matches = "jdbc:postgresql:.*")
    void batchSeparatesPreservedGroupsFromForeignAndMissingGroups() throws Exception {
        var config = new Configuration();
        config.getTypeAliasRegistry().registerAliases("com.hmdm.persistence.domain");
        config.addMapper(DeviceMapper.class);
        try (var connection = DriverManager.getConnection(System.getenv("HMDM_TEST_PG_URL"));
             var session = new SqlSessionFactoryBuilder().build(config).openSession(connection);
             var statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TEMP TABLE groups(id int, customerId int);
                    CREATE TEMP TABLE userDeviceGroupsAccess(groupId int, userId int);
                    INSERT INTO groups VALUES (1,10),(2,10),(3,20),(4,10);
                    INSERT INTO userDeviceGroupsAccess VALUES (1,42),(2,43),(3,42);
                    """);
            var mapper = session.getMapper(DeviceMapper.class);
            Integer[] ids = {1, 2, 3, 5};
            assertEquals(Set.of(new DeviceMapper.GroupAccess(1, true), new DeviceMapper.GroupAccess(2, false)),
                    Set.copyOf(mapper.groupAccess(10, 42, ids)));
            assertEquals(Set.of(new DeviceMapper.GroupAccess(1, true), new DeviceMapper.GroupAccess(2, true)),
                    Set.copyOf(mapper.groupAccess(10, null, ids)));
        }
    }
}
