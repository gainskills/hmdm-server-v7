package com.hmdm.plugins.deviceinfo.rest;

import com.hmdm.notification.PushService;
import com.hmdm.notification.persistence.domain.PushMessage;
import com.hmdm.persistence.DeviceDAO;
import com.hmdm.persistence.domain.Device;
import com.hmdm.persistence.domain.User;
import com.hmdm.persistence.domain.UserRole;
import com.hmdm.persistence.domain.UserRolePermission;
import com.hmdm.plugins.deviceinfo.persistence.DeviceInfoSettingsDAO;
import com.hmdm.plugins.deviceinfo.persistence.domain.DeviceInfoPluginSettings;
import com.hmdm.rest.json.Response.ResponseStatus;
import com.hmdm.security.SecurityContext;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class DeviceInfoPluginSettingsResourceTest {
    @Test
    void savedSettingsNotifyPreloadedTargets() {
        var user = new User();
        var role = new UserRole();
        var permission = new UserRolePermission();
        permission.setName("plugin_deviceinfo_access");
        role.setPermissions(List.of(permission));
        user.setUserRole(role);
        var devices = mock(DeviceDAO.class);
        var target = new Device();
        doAnswer(call -> {
            call.<Consumer<Device>>getArgument(2).accept(target);
            return null;
        }).when(devices).forEachPushTarget(isNull(), isNull(), any());
        var dao = mock(DeviceInfoSettingsDAO.class);
        var push = mock(PushService.class);
        var resource = new DeviceInfoPluginSettingsResource(dao, null, null, devices, push);
        var settings = new DeviceInfoPluginSettings();
        SecurityContext.init(user);
        try {
            assertEquals(ResponseStatus.OK, resource.saveSettings(settings).getStatus());
        } finally {
            SecurityContext.release();
        }
        var order = inOrder(dao, push);
        order.verify(dao).savePluginSettings(settings);
        order.verify(push).sendSimpleMessage(target, PushMessage.TYPE_CONFIG_UPDATED);
    }
}
