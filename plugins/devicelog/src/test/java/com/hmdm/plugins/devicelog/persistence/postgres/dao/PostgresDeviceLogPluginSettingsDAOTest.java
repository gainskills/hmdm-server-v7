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
        }).when(devices).forEachPushTarget(eq(8), isNull(), any());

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
}
