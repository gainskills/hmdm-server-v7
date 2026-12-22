package com.hmdm.persistence;

import com.google.inject.Injector;
import com.hmdm.event.EventService;
import com.hmdm.persistence.domain.Device;
import com.hmdm.persistence.domain.User;
import com.hmdm.persistence.domain.UserRole;
import com.hmdm.persistence.mapper.DeviceMapper;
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
