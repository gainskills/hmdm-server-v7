package com.hmdm.notification;

import com.hivemq.client.mqtt.MqttClient;
import com.hivemq.client.mqtt.datatypes.MqttQos;
import com.hivemq.client.mqtt.mqtt3.Mqtt3BlockingClient;
import com.hmdm.notification.guice.module.NotificationMqttTaskModule;
import com.hmdm.notification.persistence.domain.PushMessage;
import com.hmdm.persistence.UnsecureDAO;
import com.hmdm.persistence.domain.Device;
import com.hmdm.util.BackgroundTaskRunnerService;
import com.hmdm.util.CryptoUtil;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class EmbeddedMqttTest {
    @TempDir Path temp;
    private static final String PASSWORD = "test-only";

    @Test void connectsOverTcp() throws Exception {
        connect(false, null, true);
    }

    @Test void capsEmbeddedKeepAliveWithoutShortening600SecondRequests() throws Exception {
        int port;
        try (var socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            port = socket.getLocalPort();
        }
        var broker = new NotificationMqttTaskModule("tcp://127.0.0.1:" + port, "false", "", false,
                "", "", "", "", "test", mock(PushSenderMqtt.class));
        try {
            broker.init();
            var client = MqttClient.builder().useMqttVersion5().identifier("keepalive-test")
                    .serverHost("127.0.0.1").serverPort(port).buildBlocking();
            for (int keepAlive : new int[]{600, 900}) {
                var ack = client.connectWith().keepAlive(keepAlive).send();
                try {
                    if (keepAlive == 600) {
                        assertTrue(ack.getServerKeepAlive().isEmpty());
                    } else {
                        assertEquals(640, ack.getServerKeepAlive().orElseThrow());
                    }
                } finally {
                    client.disconnect();
                }
            }
        } finally {
            broker.shutdown();
        }
    }

    @Test void trustsEmbeddedCertificateWithoutJvmTrustChanges() throws Exception {
        connect(true, "IP:127.0.0.1", true);
    }

    @Test void rejectsWrongHostnameEvenForTrustedCertificate() throws Exception {
        connect(true, "DNS:other.example", false);
    }

    @Test void missingPemDoesNotStartPublisher() throws Exception {
        connect(true, null, false);
    }

    @Test void externalModeSkipsEmbeddedPemConfiguration() {
        var sender = mock(PushSenderMqtt.class);
        new NotificationMqttTaskModule("ssl://other.example:8883", "true", "", true,
                PASSWORD, "", "", "", "test", sender).init();
        verify(sender).init();
        verifyNoMoreInteractions(sender);
    }

    @Test void externalPublisherRecoversWhenBrokerStartsLate() throws Exception {
        verifyLateBroker("true");
    }

    @Test void embeddedTcpPublisherRecoversWhenBrokerStartsLate() throws Exception {
        verifyLateBroker("false");
    }

    private void verifyLateBroker(String external) throws Exception {
        int port;
        try (var socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            port = socket.getLocalPort();
        }
        String uri = "tcp://127.0.0.1:" + port;
        var tasks = mock(BackgroundTaskRunnerService.class);
        var retry = ArgumentCaptor.forClass(Runnable.class);
        var future = mock(java.util.concurrent.Future.class);
        doReturn(future).when(tasks).submitFixedDelayTask(retry.capture(), anyLong(), anyLong(), any());
        var queue = mock(MqttThrottledSender.class);
        var sender = new PushSenderMqtt(uri, "late", external, "", true, PASSWORD, 1, queue, tasks, null);
        var broker = new NotificationMqttTaskModule(uri, "false", "", true, PASSWORD, "", "",
                temp.resolve("mqtt.pemcfg").toString(), "test", mock(PushSenderMqtt.class));
        try {
            sender.init();
            retry.getValue().run();
            verifyNoInteractions(queue);
            broker.init();
            retry.getValue().run();
            verify(future).cancel(false);
            retry.getValue().run();
            verify(tasks).submitTask(queue);
            var publisher = ArgumentCaptor.forClass(Mqtt3BlockingClient.class);
            verify(queue).setClient(publisher.capture());
            publisher.getValue().publishWith().topic("test").payload(new byte[]{1}).send();
            publisher.getValue().disconnect();
            assertDoesNotThrow(sender::shutdown);
        } finally {
            sender.shutdown();
            broker.shutdown();
        }
    }

    private PushService standaloneService(PushSenderMqtt publisher, PushSender polling) {
        var plugin = mock(jakarta.servlet.ServletContext.class);
        var core = mock(jakarta.servlet.ServletContext.class);
        when(plugin.getInitParameter("core.context.path")).thenReturn("/mdm");
        when(plugin.getContext("/mdm")).thenReturn(core);
        var relay = new PushSenderMqtt("tcp://localhost", "", "false", "", false, "", 0, null, null, null);
        com.google.inject.Guice.createInjector(
                new com.hmdm.notification.guice.module.NotificationEngineSelectorModule(plugin),
                binder -> {
                    binder.bind(PushSenderMqtt.class).toInstance(relay);
                    binder.bind(PushSenderPolling.class).toInstance(mock(PushSenderPolling.class));
                });
        publisher.registerPublisher(core);
        var callback = ArgumentCaptor.forClass(Object.class);
        verify(core).setAttribute(eq(PushSenderMqtt.PUBLISHER_ATTRIBUTE), callback.capture());
        // Simulate startup, availability, then core undeployment.
        when(core.getAttribute(PushSenderMqtt.PUBLISHER_ATTRIBUTE)).thenReturn(null, callback.getValue(), null);
        return new PushService(relay, polling, null, null);
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 5})
    void deviceUserCanSubscribeAndReceiveButCannotPublish(long delay) throws Exception {
        InetAddress loopback = InetAddress.getByName("127.0.0.1");
        int port;
        try (ServerSocket socket = new ServerSocket(0, 1, loopback)) {
            port = socket.getLocalPort();
        }
        String uri = "tcp://127.0.0.1:" + port;
        String hashSecret = "acl-secret";
        String devicePassword = CryptoUtil.getSHA1String(NotificationMqttTaskModule.MQTT_USERNAME + hashSecret);
        var tasks = new BackgroundTaskRunnerService();
        var devices = mock(UnsecureDAO.class);
        var device = new Device();
        device.setNumber("renamed");
        device.setOldNumber("dev-1");
        when(devices.getDeviceById(1)).thenReturn(device);
        var queue = new MqttThrottledSender(delay);
        var sender = new PushSenderMqtt(uri, "acl-admin", "false", "", true, PASSWORD, delay,
                queue, tasks, devices);
        var broker = new NotificationMqttTaskModule(uri, "false", "", true, PASSWORD, "", "",
                temp.resolve("acl.pemcfg").toString(), hashSecret, sender);
        Mqtt3BlockingClient deviceClient = MqttClient.builder()
                .useMqttVersion3()
                .identifier("dev-1")
                .serverHost("127.0.0.1")
                .serverPort(port)
                .buildBlocking();
        try {
            broker.init();
            deviceClient.connectWith()
                    .simpleAuth()
                    .username(NotificationMqttTaskModule.MQTT_USERNAME)
                    .password(devicePassword.getBytes(StandardCharsets.UTF_8))
                    .applySimpleAuth()
                    .send();
            try (var publishes = deviceClient.publishes(com.hivemq.client.mqtt.MqttGlobalPublishFilter.ALL)) {
                // Device can subscribe to its own topic (client ID == topic)
                deviceClient.subscribeWith().topicFilter("dev-1").qos(MqttQos.AT_LEAST_ONCE).send();
                sender.send(new PushMessage("configUpdated", null, 1));
                sender.send(new PushMessage("custom\"command", "{\"text\":\"Héllo\"}", 1));
                var json = new com.fasterxml.jackson.databind.ObjectMapper();
                var first = json.readTree(publishes.receive(3, TimeUnit.SECONDS).orElseThrow().getPayloadAsBytes());
                assertEquals("configUpdated", first.path("messageType").textValue());
                assertFalse(first.has("payload"));
                var second = json.readTree(publishes.receive(3, TimeUnit.SECONDS).orElseThrow().getPayloadAsBytes());
                assertEquals("custom\"command", second.path("messageType").textValue());
                assertEquals("Héllo", second.path("payload").path("text").textValue());

                var polling = mock(PushSender.class);
                var plugin = standaloneService(sender, polling);
                device.setId(1);
                for (String type : java.util.List.of("before", "standalone", "after")) {
                    plugin.sendSimpleMessage(device, type);
                }
                verify(polling, times(3)).send(any());
                var relayed = json.readTree(publishes.receive(3, TimeUnit.SECONDS).orElseThrow().getPayloadAsBytes());
                assertEquals("standalone", relayed.path("messageType").textValue());
                assertTrue(publishes.receive(200, TimeUnit.MILLISECONDS).isEmpty());
            }
            // Device attempting to subscribe to another device's topic or wildcard must be rejected by Artemis ACL.
            assertThrows(com.hivemq.client.mqtt.mqtt3.exceptions.Mqtt3SubAckException.class,
                    () -> deviceClient.subscribeWith().topicFilter("dev-2").qos(MqttQos.AT_LEAST_ONCE).send());
            assertThrows(com.hivemq.client.mqtt.mqtt3.exceptions.Mqtt3SubAckException.class,
                    () -> deviceClient.subscribeWith().topicFilter("#").qos(MqttQos.AT_LEAST_ONCE).send());
            // Device attempting to publish must be rejected by Artemis ACL.
            assertThrows(Exception.class, () -> deviceClient.publishWith()
                    .topic("dev-1")
                    .payload("unauthorized".getBytes(StandardCharsets.UTF_8))
                    .qos(MqttQos.AT_LEAST_ONCE)
                    .send());
        } finally {
            if (deviceClient.getState().isConnected()) deviceClient.disconnect();
            broker.shutdown();
            tasks.shutdown();
        }
    }

    @Test void shutdownCancelsPendingAndInFlightExternalRecovery() throws Exception {
        var loopback = InetAddress.getByName("127.0.0.1");
        int port;
        try (var socket = new ServerSocket(0, 1, loopback)) {
            port = socket.getLocalPort();
        }
        var tasks = mock(BackgroundTaskRunnerService.class);
        var future = mock(java.util.concurrent.Future.class);
        var retry = ArgumentCaptor.forClass(Runnable.class);
        doReturn(future).when(tasks).submitFixedDelayTask(retry.capture(), anyLong(), anyLong(), any());
        var queue = mock(MqttThrottledSender.class);
        var sender = new PushSenderMqtt("tcp://127.0.0.1:" + port, "stop", "true", "", false, "", 1,
                queue, tasks, null);
        sender.init();
        try (var listener = new ServerSocket(port, 1, loopback);
             var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            listener.setSoTimeout(3000);
            var connecting = executor.submit(retry.getValue());
            try (var socket = listener.accept()) {
                socket.setSoTimeout(3000);
                assertEquals(0x10, socket.getInputStream().read());
                var input = socket.getInputStream();
                int length = input.read();
                assertTrue(length > 0 && length < 128);
                assertEquals(length, input.readNBytes(length).length);
                executor.submit(sender::shutdown).get(1, java.util.concurrent.TimeUnit.SECONDS);
                verify(future).cancel(false);
                // Complete the handshake after shutdown. The late client must disconnect.
                socket.getOutputStream().write(new byte[]{0x20, 2, 0, 0});
                assertEquals(0xe0, input.read());
            }
            connecting.get(3, java.util.concurrent.TimeUnit.SECONDS);
            retry.getValue().run();
            listener.setSoTimeout(200);
            assertThrows(java.net.SocketTimeoutException.class, listener::accept);
            verifyNoInteractions(queue);
        } finally {
            sender.shutdown();
        }
    }

    private void connect(boolean tls, String san, boolean success) throws Exception {
        String key = temp.resolve("key.pem").toString();
        String cert = temp.resolve("cert.pem").toString();
        if (san != null) {
            Process openssl = new ProcessBuilder("openssl", "req", "-x509", "-nodes", "-newkey", "rsa:2048",
                    "-keyout", key, "-out", cert, "-subj", "/CN=localhost", "-addext", "subjectAltName=" + san,
                    "-days", "1").redirectErrorStream(true).start();
            String output = new String(openssl.getInputStream().readAllBytes());
            assertEquals(0, openssl.waitFor(), output);
        }
        InetAddress loopback = InetAddress.getByName("127.0.0.1");
        int port;
        try (ServerSocket socket = new ServerSocket(0, 1, loopback)) {
            port = socket.getLocalPort();
        }
        String uri = (tls ? "ssl" : "tcp") + "://127.0.0.1:" + port;
        var queue = mock(MqttThrottledSender.class);
        var sender = new PushSenderMqtt(uri, "test", "false", cert, true, PASSWORD, 1,
                queue, mock(BackgroundTaskRunnerService.class), null);
        var broker = new NotificationMqttTaskModule(uri, "false", "", true, PASSWORD, key, cert,
                temp.resolve("mqtt.pemcfg").toString(), "test", sender);
        try {
            if (!success) {
                var failure = assertThrows(IllegalStateException.class, broker::init);
                if (san != null) assertTrue(failure.getMessage().contains("verified TLS"), failure.toString());
                verifyNoInteractions(queue);
                return;
            }
            broker.init();
            var publisher = ArgumentCaptor.forClass(Mqtt3BlockingClient.class);
            verify(queue).setClient(publisher.capture());
            publisher.getValue().publishWith().topic("test").payload(new byte[]{1}).qos(MqttQos.EXACTLY_ONCE).send();
        } finally {
            broker.shutdown();
        }
    }
}
