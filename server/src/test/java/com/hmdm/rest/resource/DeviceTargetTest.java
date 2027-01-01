package com.hmdm.rest.resource;

import com.hmdm.notification.PushService;
import com.hmdm.persistence.DeviceDAO;
import com.hmdm.persistence.GroupDAO;
import com.hmdm.persistence.domain.Group;
import com.hmdm.persistence.domain.Device;
import com.hmdm.persistence.domain.DeviceSearchRequest;
import com.hmdm.persistence.domain.User;
import com.hmdm.persistence.domain.UserRole;
import com.hmdm.persistence.domain.UserRolePermission;
import com.hmdm.rest.json.DeviceGroupBulkRequest;
import com.hmdm.rest.json.LookupItem;
import com.hmdm.rest.json.PushRequest;
import com.hmdm.rest.json.Response.ResponseStatus;
import com.hmdm.security.SecurityContext;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DeviceTargetTest {
    private final DeviceDAO devices = mock(DeviceDAO.class);

    @Test void ambiguousSerialDoesNotTriggerEnrollment() {
        var lookup = mock(com.hmdm.persistence.UnsecureDAO.class);
        when(lookup.getDeviceByImeiOrSerial("shared")).thenThrow(new org.apache.ibatis.exceptions.TooManyResultsException());
        var resource = new SyncResource(lookup, null, mock(com.google.inject.Injector.class), null, devices,
                "", "", false, "", false, "", "", "", "");
        assertEquals("error.notfound.device", resource.getDeviceSetting("shared", null, null).getMessage());
        verify(lookup, never()).createNewDeviceOnDemand(anyString());
        verify(lookup, never()).isSingleCustomer();
    }

    @Test void invalidPaginationDoesNotReachTheMapper() {
        var resource = new DeviceResource(devices, null, null, null, null, null);
        var request = new DeviceSearchRequest();
        for (int[] page : List.of(new int[]{0, 1}, new int[]{1, -1}, new int[]{1, 0},
                new int[]{1, 1001}, new int[]{Integer.MAX_VALUE, 2})) {
            request.setPageNum(page[0]);
            request.setPageSize(page[1]);
            assertEquals(ResponseStatus.ERROR, resource.getAllDevices(request).getStatus());
        }
        verifyNoInteractions(devices);
    }

    @Test void bulkGroupsRequireAnExplicitActionBeforeChangingAnyDevice() {
        initUser("edit_devices");
        try {
            var push = mock(PushService.class);
            var resource = new DeviceResource(devices, null, push, null, null, null);
            var request = new DeviceGroupBulkRequest();
            assertEquals(ResponseStatus.ERROR, resource.updateDeviceGroupBulk(null).getStatus());
            assertEquals(ResponseStatus.ERROR, resource.updateDeviceGroupBulk(request).getStatus());
            request.setIds(List.of(42));
            request.setGroups(List.of(new LookupItem(7, "fleet")));
            for (String action : new String[]{null, "", "typo"}) {
                request.setAction(action);
                assertEquals(ResponseStatus.ERROR, resource.updateDeviceGroupBulk(request).getStatus());
            }
            verifyNoInteractions(devices, push);
            for (String action : List.of("set", "remove")) {
                request.setAction(action);
                assertEquals(ResponseStatus.OK, resource.updateDeviceGroupBulk(request).getStatus());
                verify(devices).changeDeviceGroups(42, request.getGroups(), action.equals("set"));
            }
            when(devices.changeDeviceGroups(42, request.getGroups(), false))
                    .thenThrow(com.hmdm.security.SecurityException.onCustomerDataAccessViolation(42, "device"));
            assertEquals("error.permission.denied", resource.updateDeviceGroupBulk(request).getMessage());
            verifyNoInteractions(push);
        } finally {
            SecurityContext.release();
        }
    }

    private void initUser(String permissionName) {
        var user = new User();
        var permission = new UserRolePermission();
        permission.setName(permissionName);
        var role = new UserRole();
        role.setPermissions(List.of(permission));
        user.setUserRole(role);
        SecurityContext.init(user);
    }

    @Test void overlappingGroupsAndExplicitNumbersSendOncePerDevice() {
        initUser("push_api");
        try {
            var target = new Device();
            target.setId(42);
            var group = new Group();
            group.setId(1);
            var groups = mock(GroupDAO.class);
            when(groups.getGroupByName("fleet")).thenReturn(group);
            when(devices.getDeviceByNumber("unit")).thenReturn(target);
            doAnswer(call -> {
                call.<Consumer<Device>>getArgument(1).accept(target);
                return null;
            }).when(devices).forEachGroupPushTarget(eq(java.util.Set.of(1)), any());
            var push = mock(PushService.class);
            var request = new PushRequest();
            request.setMessageType("test");
            request.setGroups(List.of("fleet", "fleet"));
            request.setDeviceNumbers(List.of("unit", "unit"));
            assertEquals(ResponseStatus.OK, new PushApiResource(push, devices, groups).sendPush(request).getStatus());
            verify(push).send(any(), same(target));
            verify(devices).forEachGroupPushTarget(eq(java.util.Set.of(1)), any());
        } finally {
            SecurityContext.release();
        }
    }

    @Test void broadcastUsesScopedPagesAndPreloadedDevices() {
        initUser("push_api");
        try {
            var target = new Device();
            target.setId(42);
            doAnswer(call -> {
                Consumer<Device> send = call.getArgument(2);
                send.accept(target);
                return null;
            }).when(devices).forEachPushTarget(isNull(), isNull(), any());
            var push = mock(PushService.class);
            var request = new PushRequest();
            request.setBroadcast(true);
            request.setMessageType("test");
            assertEquals(ResponseStatus.OK, new PushApiResource(push, devices, null).sendPush(request).getStatus());
            verify(push).send(argThat(message -> message.getDeviceId() == 42), same(target));
            verify(devices, never()).getAllDevices(any());
        } finally {
            SecurityContext.release();
        }
    }
}
