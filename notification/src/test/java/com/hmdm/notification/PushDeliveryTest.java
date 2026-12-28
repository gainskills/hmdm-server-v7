package com.hmdm.notification;

import com.hmdm.notification.persistence.NotificationDAO;
import com.hmdm.notification.rest.NotificationResource;
import com.hmdm.persistence.UnsecureDAO;
import com.hmdm.persistence.domain.Device;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class PushDeliveryTest {
    @Test
    void ambiguousOldNumberDoesNotDrainEitherQueue() {
        var devices = mock(UnsecureDAO.class);
        var notifications = mock(NotificationDAO.class);
        var resource = new NotificationResource(devices, notifications, false, "");
        when(devices.getDeviceByOldNumber("shared")).thenThrow(new org.apache.ibatis.exceptions.TooManyResultsException());
        var response = resource.getPushMessages("shared", null);
        assertEquals("error.notfound.device", response.getMessage());
        verifyNoInteractions(notifications);
    }

    @Test
    void currentNumberTakesPrecedenceOverAnotherDevicesOldNumber() {
        var devices = mock(UnsecureDAO.class);
        var notifications = mock(NotificationDAO.class);
        var resource = new NotificationResource(devices, notifications, false, "");
        var device = new Device();
        device.setId(12);
        when(devices.getDeviceByNumber("shared")).thenReturn(device);
        resource.getPushMessages("shared", null);
        verify(devices, never()).getDeviceByOldNumber(anyString());
        verify(notifications).getPendingMessagesForDelivery(12);
        verifyNoMoreInteractions(notifications);
    }
}
