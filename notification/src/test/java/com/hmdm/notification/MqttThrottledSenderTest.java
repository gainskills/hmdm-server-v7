package com.hmdm.notification;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.hivemq.client.mqtt.MqttClientState;
import com.hivemq.client.mqtt.datatypes.MqttQos;
import com.hivemq.client.mqtt.mqtt3.Mqtt3BlockingClient;
import com.hmdm.notification.persistence.domain.PushMessage;
import com.hmdm.persistence.UnsecureDAO;
import com.hmdm.persistence.domain.Device;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MqttThrottledSenderTest {
    private final Mqtt3BlockingClient client = mock(Mqtt3BlockingClient.class, RETURNS_DEEP_STUBS);
    private final MqttThrottledSender sender = new MqttThrottledSender(1);
    private final MqttEnvelope command = new MqttEnvelope("device", new byte[]{1}, MqttQos.EXACTLY_ONCE);

    @Test void ambiguousFailureDoesNotRepublishAndNextCommandStillRuns() throws Exception {
        var sender = new MqttThrottledSender(30_000);
        when(client.getState()).thenReturn(MqttClientState.CONNECTED);
        var publish = client.publishWith().topic("device").payload(command.getPayload()).qos(command.getQos());
        doThrow(new IllegalStateException("lost acknowledgement")).doNothing().when(publish).send();
        sender.setClient(client);
        sender.send(command);
        sender.send(new MqttEnvelope("next", new byte[]{2}, MqttQos.EXACTLY_ONCE));
        var builder = client.publishWith();
        Thread worker = Thread.startVirtualThread(sender);
        try {
            verify(builder, timeout(6000)).topic("next");
            verify(publish, times(1)).send();
        } finally {
            sender.shutdown();
            worker.join(2000);
        }
    }

    @Test void fullQueueRejectsNewCommands() {
        when(client.getState()).thenReturn(MqttClientState.CONNECTED);
        sender.setClient(client);
        for (int i = 0; i < 10_000; i++) assertTrue(sender.offer(command));
        var logger = (Logger) LoggerFactory.getLogger(MqttThrottledSender.class);
        var previousLevel = logger.getLevel();
        var warnings = new ListAppender<ILoggingEvent>();
        warnings.start();
        logger.addAppender(warnings);
        try {
            logger.setLevel(Level.WARN);
            for (int i = 0; i < 100; i++) assertFalse(sender.offer(command));
            assertEquals(1, warnings.list.stream()
                    .filter(event -> event.getMessage().startsWith("MQTT queue full")).count());
        } finally {
            logger.setLevel(previousLevel);
            logger.detachAppender(warnings);
            warnings.stop();
        }
    }

    @Test void disconnectedPausesDrainingUntilReconnected() throws Exception {
        when(client.getState()).thenReturn(MqttClientState.CONNECTED, MqttClientState.CONNECTED,
                MqttClientState.DISCONNECTED, MqttClientState.CONNECTED);
        sender.setClient(client);
        sender.send(command);
        sender.send(new MqttEnvelope("next", new byte[]{2}, MqttQos.EXACTLY_ONCE));
        var builder = client.publishWith();
        Thread worker = Thread.startVirtualThread(sender);
        try {
            verify(builder, timeout(3000)).topic("device");
            verify(builder, timeout(3000)).topic("next");
        } finally {
            sender.shutdown();
            worker.join(2000);
        }
    }

    @Test void disconnectAfterTakeKeepsTheHeadOfTheQueue() throws Exception {
        when(client.getState()).thenReturn(MqttClientState.CONNECTED, MqttClientState.CONNECTED,
                MqttClientState.CONNECTED, MqttClientState.DISCONNECTED, MqttClientState.CONNECTED);
        sender.setClient(client);
        sender.send(command);
        sender.send(new MqttEnvelope("next", new byte[]{2}, MqttQos.EXACTLY_ONCE));
        var builder = client.publishWith();
        Thread worker = Thread.startVirtualThread(sender);
        try {
            verify(builder, timeout(3000)).topic("next");
            var order = inOrder(builder);
            order.verify(builder).topic("device");
            order.verify(builder).topic("next");
        } finally {
            sender.shutdown();
            worker.join(2000);
        }
    }

    @Test void batchUsesPreviousNumberAndStillDeliversToPollingWithoutAnotherLookup() throws Exception {
        var dao = mock(UnsecureDAO.class);
        var direct = new PushSenderMqtt("tcp://localhost", "", "false", "", false, "", 0, sender, null, dao);
        var field = PushSenderMqtt.class.getDeclaredField("client");
        field.setAccessible(true);
        field.set(direct, client);
        when(client.getState()).thenReturn(MqttClientState.CONNECTED);
        var polling = mock(PushSender.class);
        var service = new PushService(direct, polling, null, null);
        var device = new Device();
        device.setId(1);
        device.setNumber("new");
        device.setOldNumber("old");
        var message = new PushMessage("test", null, 1);
        service.send(message, device);
        verify(client.publishWith()).topic("old");
        verify(polling).send(message);
        verifyNoInteractions(dao);
        device.setId(2);
        assertThrows(IllegalArgumentException.class, () -> service.send(message, device));
        verifyNoMoreInteractions(polling);
    }

    @Test void directSenderSkipsOfflineLookupAndDoesNotRetryLostAck() throws Exception {
        var dao = mock(UnsecureDAO.class);
        var direct = new PushSenderMqtt("tcp://localhost", "", "false", "", false, "", 0, sender, null, dao);
        var field = PushSenderMqtt.class.getDeclaredField("client");
        field.setAccessible(true);
        field.set(direct, client);
        var message = new PushMessage("test", null, 1);
        when(client.getState()).thenReturn(MqttClientState.DISCONNECTED);
        direct.send(message);
        verifyNoInteractions(dao);
        verify(client, never()).publishWith();

        var device = new Device();
        device.setNumber("device");
        when(dao.getDeviceById(1)).thenReturn(device);
        when(client.getState()).thenReturn(MqttClientState.CONNECTED);
        var publish = client.publishWith().topic("device").payload(any(byte[].class)).qos(MqttQos.EXACTLY_ONCE);
        doThrow(new IllegalStateException("lost acknowledgement")).when(publish).send();
        clearInvocations(client);
        direct.send(message);
        verify(client).publishWith();
        verify(publish).send();
    }

    @Test void offlineCommandIsNotQueuedForLaterDelivery() throws Exception {
        when(client.getState()).thenReturn(MqttClientState.DISCONNECTED);
        sender.setClient(client);
        sender.send(command);
        when(client.getState()).thenReturn(MqttClientState.CONNECTED);
        sender.send(new MqttEnvelope("next", new byte[]{2}, MqttQos.EXACTLY_ONCE));
        var builder = client.publishWith();
        Thread worker = Thread.startVirtualThread(sender);
        try {
            verify(builder, timeout(3000)).topic("next");
            verify(builder, never()).topic("device");
        } finally {
            sender.shutdown();
            worker.join(2000);
        }
    }
}
