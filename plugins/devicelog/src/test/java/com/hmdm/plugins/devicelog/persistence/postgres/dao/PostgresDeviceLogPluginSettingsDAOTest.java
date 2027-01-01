package com.hmdm.plugins.devicelog.persistence.postgres.dao;

import com.hmdm.notification.PushService;
import com.hmdm.notification.persistence.domain.PushMessage;
import com.hmdm.persistence.DeviceDAO;
import com.hmdm.persistence.GroupDAO;
import com.hmdm.persistence.domain.Device;
import com.hmdm.persistence.domain.User;
import com.hmdm.persistence.domain.UserRole;
import com.hmdm.persistence.domain.UserRolePermission;
import com.hmdm.plugins.devicelog.persistence.postgres.dao.domain.PostgresDeviceLogPluginSettings;
import com.hmdm.plugins.devicelog.persistence.postgres.dao.domain.PostgresDeviceLogRule;
import com.hmdm.plugins.devicelog.persistence.postgres.dao.mapper.PostgresDeviceLogMapper;
import com.hmdm.plugins.devicelog.rest.resource.DeviceLogSettingsResource;
import com.hmdm.rest.json.LookupItem;
import com.hmdm.rest.json.Response.ResponseStatus;
import com.hmdm.security.SecurityContext;
import com.hmdm.security.SecurityException;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PostgresDeviceLogPluginSettingsDAOTest {
    private final PostgresDeviceLogMapper mapper = mock(PostgresDeviceLogMapper.class);
    private final DeviceDAO devices = mock(DeviceDAO.class);
    private final GroupDAO groups = mock(GroupDAO.class);
    private final PostgresDeviceLogPluginSettingsDAO dao =
            new PostgresDeviceLogPluginSettingsDAO(mapper, groups, null, null);
    private final PostgresDeviceLogRule original = new PostgresDeviceLogRule();
    private final PostgresDeviceLogRule replacement = new PostgresDeviceLogRule();
    private final PushService push = mock(PushService.class);
    private final DeviceLogSettingsResource resource = new DeviceLogSettingsResource(dao, devices, push);

    @BeforeEach
    void init() {
        var user = new User();
        user.setId(42);
        user.setCustomerId(10);
        user.setAllDevicesAvailable(false);
        var permission = new UserRolePermission();
        permission.setName("plugin_devicelog_access");
        var role = new UserRole();
        role.setPermissions(List.of(permission));
        user.setUserRole(role);
        SecurityContext.init(user);

        when(groups.canAccessGroup(8)).thenReturn(true);
        var settings = new PostgresDeviceLogPluginSettings();
        settings.setCustomerId(10);
        settings.setId(1);
        when(mapper.findPluginSettingsByCustomerId(10)).thenReturn(settings);
        when(mapper.getPluginSettingsByRuleIdForAuthorization(5)).thenReturn(settings);
        original.setId(5);
        when(mapper.getPluginSettingsRule(5)).thenReturn(original);
        replacement.setId(5);
        replacement.setGroupId(8);
    }

    @AfterEach
    void release() {
        SecurityContext.release();
    }

    @Test
    void restrictedEditorCannotReplaceOrDeleteWiderRules() {
        assertDenied();
        original.setConfigurationId(9);
        assertDenied();
        original.setConfigurationId(null);
        original.setGroupId(7);
        assertDenied();
        original.setGroupId(null);
        when(mapper.getPluginSettingsRuleDevices(5)).thenReturn(List.of(new LookupItem(3, "hidden")));
        assertDenied();
        verify(mapper, never()).updatePluginSettingsRule(any());
        verify(mapper, never()).deletePluginSettingRule(anyInt());
        verify(mapper, never()).deletePluginSettingsRuleDevices(anyInt());
        verifyNoInteractions(devices, push);
    }

    private void assertDenied() {
        assertThrows(SecurityException.class, () -> dao.savePluginSettingsRule(replacement));
        assertEquals(ResponseStatus.ERROR, resource.removeRule(5).getStatus());
    }

    @Test
    void submittedScopeMustBeAccessibleInFull() {
        original.setGroupId(8);
        replacement.setGroupId(7);
        assertThrows(SecurityException.class, () -> dao.savePluginSettingsRule(replacement));
        replacement.setGroupId(null);
        assertThrows(SecurityException.class, () -> dao.savePluginSettingsRule(replacement));
        replacement.setDevices(List.of(new LookupItem(3, "allowed"), new LookupItem(4, "hidden")));
        when(mapper.getAccessibleRuleDevices(10, 42, new Integer[]{3, 4})).thenReturn(List.of(device(3)));
        assertThrows(SecurityException.class, () -> dao.savePluginSettingsRule(replacement));
        verify(mapper).getAccessibleRuleDevices(10, 42, new Integer[]{3, 4});
        verify(mapper, never()).updatePluginSettingsRule(any());
        verifyNoInteractions(devices);
    }

    @Test
    void editingRuleRefreshesFormerAndCurrentTargetsOnceAfterWrite() {
        original.setGroupId(8);
        var former = device(3);
        var current = device(4);
        var groupOnly = device(6);
        when(mapper.getPluginSettingsRuleDevices(5)).thenReturn(List.of(new LookupItem(3, "old")));
        when(mapper.getAccessibleRuleDevices(10, 42, new Integer[]{3})).thenReturn(List.of(former));
        when(mapper.getAccessibleRuleDevices(10, 42, new Integer[]{4})).thenReturn(List.of(current));
        doAnswer(call -> {
            Consumer<Device> send = call.getArgument(2);
            send.accept(device(4));
            send.accept(groupOnly);
            return null;
        }).when(devices).forEachScopedPushTarget(eq(java.util.Set.of(8)), eq(java.util.Set.of()), any());

        assertEquals(ResponseStatus.OK, resource.saveSettingsRule("""
                {"id":5,"devices":[{"id":4,"name":"new"}]}
                """).getStatus());
        var order = inOrder(mapper, push);
        order.verify(mapper).insertPluginSettingsRuleDevices(5, List.of(4));
        order.verify(push, times(3)).sendSimpleMessage(any(Device.class), eq(PushMessage.TYPE_CONFIG_UPDATED));
        for (Device target : List.of(former, current, groupOnly)) {
            verify(push).sendSimpleMessage(target, PushMessage.TYPE_CONFIG_UPDATED);
        }
        verifyNoMoreInteractions(push);
        verify(devices, never()).forEachPushTarget(isNull(), isNull(), any());
    }

    @Test
    void narrowingGlobalRuleRefreshesFleetOnce() {
        SecurityContext.get().getCurrentUser().orElseThrow().setAllDevicesAvailable(true);
        assertEquals(ResponseStatus.OK, resource.saveSettingsRule("{\"id\":5,\"groupId\":8}").getStatus());
        verify(devices).forEachPushTarget(isNull(), isNull(), any());
        verifyNoMoreInteractions(devices);
    }

    @Test
    void groupAndExplicitTargetsAreNotifiedOnceAfterDeletion() {
        original.setGroupId(8);
        var shared = device(3);
        var other = device(4);
        when(mapper.getPluginSettingsRuleDevices(5)).thenReturn(List.of(new LookupItem(3, "shared")));
        when(mapper.getAccessibleRuleDevices(10, 42, new Integer[]{3})).thenReturn(List.of(shared));
        doAnswer(call -> {
            Consumer<Device> send = call.getArgument(2);
            send.accept(device(3));
            send.accept(other);
            return null;
        }).when(devices).forEachScopedPushTarget(eq(java.util.Set.of(8)), eq(java.util.Set.of()), any());

        assertEquals(ResponseStatus.OK, resource.removeRule(5).getStatus());
        var order = inOrder(mapper, push);
        order.verify(mapper).deletePluginSettingRule(5);
        order.verify(push).sendSimpleMessage(shared, PushMessage.TYPE_CONFIG_UPDATED);
        order.verify(push).sendSimpleMessage(other, PushMessage.TYPE_CONFIG_UPDATED);
        verifyNoMoreInteractions(push);
    }

    private static Device device(int id) {
        var device = new Device();
        device.setId(id);
        return device;
    }

    @Test
    void standaloneReadInitializesOnceAndEmbeddedEventDoesNotReuseDonorRules() {
        SecurityContext.release();
        var rows = new java.util.HashMap<Integer, PostgresDeviceLogPluginSettings>();
        var master = new PostgresDeviceLogPluginSettings();
        master.setId(1);
        master.setCustomerId(1);
        master.setLogsPreservePeriod(17);
        var donor = new PostgresDeviceLogRule();
        donor.setId(9);
        donor.setSettingId(1);
        master.setRules(List.of(donor));
        rows.put(1, master);
        var db = mock(PostgresDeviceLogMapper.class, call -> {
            switch (call.getMethod().getName()) {
                case "findPluginSettingsByCustomerId": return rows.get(call.getArgument(0));
                case "lockSettingsCustomer": return call.getArgument(0);
                case "insertPluginSettings": {
                    PostgresDeviceLogPluginSettings settings = call.getArgument(0);
                    settings.setId(20);
                    assertNull(rows.putIfAbsent(settings.getCustomerId(), settings), "duplicate initialization");
                    return null;
                }
                case "copyPortableSettingsRules": {
                    assertEquals(20, (int) call.getArgument(0));
                    assertEquals(10, (int) call.getArgument(1));
                    var copy = new PostgresDeviceLogRule();
                    copy.setId(30);
                    copy.setSettingId(20);
                    rows.get(10).setRules(List.of(copy));
                    return 1;
                }
                default: return RETURNS_DEFAULTS.answer(call);
            }
        });
        var settingsDAO = new PostgresDeviceLogPluginSettingsDAO(db, null, null, null);
        var initialized = settingsDAO.getPluginSettings(10);
        assertNotNull(initialized);
        assertEquals(17, initialized.getLogsPreservePeriod());
        assertEquals("30", initialized.getRules().getFirst().getIdentifier());
        var customer = new com.hmdm.persistence.domain.Customer();
        customer.setId(10);
        new com.hmdm.plugins.devicelog.persistence.CustomerCreatedEventListener(settingsDAO, null, null)
                .onEvent(new com.hmdm.event.CustomerCreatedEvent(customer));
        assertSame(initialized, settingsDAO.getPluginSettings(10));
        assertEquals(9, donor.getId());
        assertEquals(1, donor.getSettingId());
        verify(db, never()).updatePluginSettingsRule(any());
    }
}
