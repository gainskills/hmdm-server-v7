package com.hmdm.plugins.messaging.rest;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hmdm.notification.PushService;
import com.hmdm.notification.persistence.domain.PushMessage;
import com.hmdm.persistence.DeviceDAO;
import com.hmdm.persistence.domain.Device;
import com.hmdm.persistence.domain.User;
import com.hmdm.persistence.domain.UserRole;
import com.hmdm.persistence.domain.UserRolePermission;
import com.hmdm.plugins.messaging.persistence.MessagingDAO;
import com.hmdm.plugins.messaging.persistence.domain.Message;
import com.hmdm.plugins.messaging.rest.json.SendRequest;
import com.hmdm.security.SecurityContext;
import com.hmdm.rest.json.Response.ResponseStatus;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.*;

class MessagingResourceTest {
    @Test
    void messageDiagnosticsOmitContent() {
        var message = new Message();
        message.setMessage("private-content");
        var filter = new com.hmdm.plugins.messaging.rest.json.MessageFilter();
        filter.setMessageFilter("private-content");
        filter.setDeviceFilter("private-content");
        assertFalse(message.toString().contains("private-content"));
        assertFalse(filter.toString().contains("private-content"));
    }

    @BeforeEach
    void init() {
        var permission = new UserRolePermission();
        permission.setName("plugin_messaging_send");
        var role = new UserRole();
        role.setPermissions(List.of(permission));
        var user = new User();
        user.setUserRole(role);
        SecurityContext.init(user);
    }

    @AfterEach
    void release() {
        SecurityContext.release();
    }

    @Test
    void invalidScopesNeverBroadcastAndValidScopesReusePagedTargets() {
        var messages = mock(MessagingDAO.class);
        var devices = mock(DeviceDAO.class);
        var pushes = mock(PushService.class);
        var resource = new MessagingResource(messages, null, devices, pushes, null);
        var request = new SendRequest();
        request.setMessage("hello");
        for (String scope : List.of("group", "configuration", "unknown")) {
            request.setScope(scope);
            for (int id : List.of(-1, 0)) {
                request.setGroupId(id);
                request.setConfigurationId(id);
                assertEquals(ResponseStatus.ERROR, resource.sendMessage(request).getStatus());
            }
        }
        verifyNoInteractions(messages, devices, pushes);

        var target = new Device();
        target.setId(7);
        doAnswer(call -> {
            call.<Consumer<Device>>getArgument(2).accept(target);
            return null;
        }).when(devices).forEachPushTarget(any(), any(), any());
        request.setGroupId(8);
        request.setConfigurationId(9);
        for (String scope : List.of("group", "configuration", "all")) {
            request.setScope(scope);
            assertEquals(ResponseStatus.OK, resource.sendMessage(request).getStatus());
        }
        verify(devices).forEachPushTarget(eq(8), isNull(), any());
        verify(devices).forEachPushTarget(isNull(), eq(9), any());
        verify(devices).forEachPushTarget(isNull(), isNull(), any());
        verify(pushes, times(3)).send(any(), same(target));
    }

    @Test void preservesMultilineTextInMqttAndPollingPayloads() throws Exception {
        var messages = mock(MessagingDAO.class);
        doAnswer(call -> {
            call.getArgument(0, Message.class).setId(123);
            return null;
        }).when(messages).insertMessage(any());
        var devices = mock(DeviceDAO.class);
        var device = new Device();
        device.setId(7);
        when(devices.getDeviceByNumber("device")).thenReturn(device);
        var pushes = mock(PushService.class);
        var resource = new MessagingResource(messages, null, devices, pushes, null);
        var request = new SendRequest();
        request.setScope("device");
        request.setDeviceNumber("device");
        request.setMessage("Message \"one\"\nC:\\temp\\file\tHéllo\b\f\0\037end");
        resource.sendMessage(request);
        var sent = ArgumentCaptor.forClass(PushMessage.class);
        verify(pushes).send(sent.capture(), same(device));
        var push = sent.getValue();
        assertEquals(7, push.getDeviceId());
        assertEquals("textMessage", push.getMessageType());
        var json = new ObjectMapper();
        var payload = json.readTree(push.getPayload());
        assertEquals(123, payload.path("id").intValue());
        assertEquals(request.getMessage(), payload.path("text").textValue());
        assertEquals(push.getPayload(), json.readTree(push.toJsonString()).path("payload").textValue());
    }
}
