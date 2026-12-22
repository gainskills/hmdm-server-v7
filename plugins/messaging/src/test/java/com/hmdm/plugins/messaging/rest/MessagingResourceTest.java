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
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class MessagingResourceTest {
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
        var permission = new UserRolePermission();
        permission.setName("plugin_messaging_send");
        var role = new UserRole();
        role.setPermissions(List.of(permission));
        var user = new User();
        user.setUserRole(role);
        SecurityContext.init(user);
        try {
            resource.sendMessage(request);
        } finally {
            SecurityContext.release();
        }
        var sent = ArgumentCaptor.forClass(PushMessage.class);
        verify(pushes).send(sent.capture());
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
