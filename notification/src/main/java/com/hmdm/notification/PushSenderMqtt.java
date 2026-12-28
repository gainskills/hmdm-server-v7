package com.hmdm.notification;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.common.util.concurrent.RateLimiter;
import com.hivemq.client.mqtt.MqttClient;
import com.hivemq.client.mqtt.datatypes.MqttQos;
import com.hivemq.client.mqtt.mqtt3.Mqtt3BlockingClient;
import com.hmdm.notification.guice.module.NotificationMqttTaskModule;
import com.hmdm.notification.persistence.domain.PushMessage;
import com.hmdm.persistence.UnsecureDAO;
import com.hmdm.persistence.domain.Device;
import com.hmdm.util.BackgroundTaskRunnerService;
import com.hmdm.util.StringUtil;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import jakarta.inject.Singleton;
import jakarta.servlet.ServletContext;
import java.util.function.BiConsumer;
import java.net.URI;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import javax.net.ssl.TrustManagerFactory;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Singleton
public class PushSenderMqtt implements PushSender {
    private static final Logger log = LoggerFactory.getLogger(PushSenderMqtt.class);
    private static final int MAX_CONNECT_RETRIES = 3;
    private static final long RECOVERY_INTERVAL_SECONDS = 30;
    private static final long RETRY_DELAY_MS = 1000;

    public static final String PUBLISHER_ATTRIBUTE = "com.hmdm.notification.mqtt.publisher";

    @com.google.inject.Inject(optional = true)
    @Named("notification.plugin")
    private ServletContext plugin;

    private final String caPath;
    private String serverUri;
    private String clientTag;
    private String mqttExternal;
    private boolean mqttAuth;
    private String mqttAdminPassword;
    private UnsecureDAO unsecureDAO;
    private volatile Mqtt3BlockingClient client;
    private volatile Future<?> startupRecovery;
    private volatile boolean stopped;
    private boolean initialized;
    private MqttThrottledSender throttledSender;
    private BackgroundTaskRunnerService taskRunner;
    private long mqttDelay;

    // Connection parameters saved for reconnection
    private String connectHost;
    private int connectPort;
    private boolean connectSSL;
    private boolean isExternal;

    @Inject
    public PushSenderMqtt(
            @Named("mqtt.server.uri") String serverUri,
            @Named("mqtt.client.tag") String clientTag,
            @Named("mqtt.external") String mqttExternal,
            @Named("mqtt.ca.path") String caPath,
            @Named("mqtt.auth") boolean mqttAuth,
            @Named("mqtt.admin.password") String mqttAdminPassword,
            @Named("mqtt.message.delay") long mqttDelay,
            MqttThrottledSender throttledSender,
            BackgroundTaskRunnerService taskRunner,
            UnsecureDAO unsecureDAO) {
        this.serverUri = serverUri;
        this.caPath = caPath;
        this.clientTag = clientTag;
        this.mqttExternal = mqttExternal;
        this.mqttAuth = mqttAuth;
        this.mqttAdminPassword = mqttAdminPassword;
        this.mqttDelay = mqttDelay;
        this.throttledSender = throttledSender;
        this.taskRunner = taskRunner;
        this.unsecureDAO = unsecureDAO;
    }

    private static final class CaConfigurationException extends RuntimeException {
        CaConfigurationException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    @Override
    public void init() {
        synchronized (this) {
            if (stopped || initialized || client != null || startupRecovery != null) return;
            initialized = true;
        }
        isExternal = "1".equals(mqttExternal) || "true".equalsIgnoreCase(mqttExternal);

        try {
            // Parse protocol, host and port using URI for IPv6 safety
            URI uri = URI.create(serverUri);
            connectSSL = "ssl".equals(uri.getScheme());
            connectPort = uri.getPort() > 0 ? uri.getPort() : (connectSSL ? 8883 : 1883);
            connectHost = uri.getHost();

            connectAndStart(MAX_CONNECT_RETRIES);
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            if (!isExternal && connectSSL) {
                throw new IllegalStateException("Cannot establish verified TLS to the embedded MQTT broker", e);
            }
            if (connectHost != null && !Thread.currentThread().isInterrupted()) {
                synchronized (this) {
                    if (!stopped && client == null && startupRecovery == null) {
                        if (e instanceof CaConfigurationException) {
                            log.error("Failed to load MQTT CA certificate from {}, retrying every {} seconds",
                                    caPath, RECOVERY_INTERVAL_SECONDS, e);
                        } else {
                            log.warn("MQTT broker unavailable, retrying every {} seconds",
                                    RECOVERY_INTERVAL_SECONDS, e);
                        }
                        startupRecovery = taskRunner.submitFixedDelayTask(this::retryStartup,
                                RECOVERY_INTERVAL_SECONDS, RECOVERY_INTERVAL_SECONDS, TimeUnit.SECONDS);
                    }
                }
            } else {
                log.error("Failed to initialize MQTT client", e);
            }
        }
    }

    private Mqtt3BlockingClient buildClient() throws Exception {
        // Flipped on Netty's event loop upon CONNACK, before any subsequent disconnect can fire.
        var connectedOnce = new AtomicBoolean(false);
        var clientBuilder = MqttClient.builder()
                .useMqttVersion3()
                .identifier("HMDMServer" + clientTag)
                .addConnectedListener(context -> connectedOnce.set(true))
                .addDisconnectedListener(context -> {
                    // An initial handshake failure must return to the bounded startup retry loop.
                    if (!stopped && connectedOnce.get()
                            && context.getSource() != com.hivemq.client.mqtt.lifecycle.MqttDisconnectSource.USER) {
                        context.getReconnector().reconnect(true)
                                .delay(1L << Math.min(5, context.getReconnector().getAttempts()),
                                        java.util.concurrent.TimeUnit.SECONDS);
                    }
                });

        // Build one transport so that applying timeouts also preserves TLS and the endpoint.
        var transport = clientBuilder.transportConfig()
                .serverHost(connectHost)
                .serverPort(connectPort)
                .socketConnectTimeout(5, TimeUnit.SECONDS)
                .mqttConnectTimeout(10, TimeUnit.SECONDS);
        if (connectSSL) {
            // Keep the configured DNS name for TLS identity even when DNS routes locally.
            if (caPath.isBlank()) {
                transport.sslWithDefaultConfig();
            } else {
                // Scope private CA trust to this publisher. The broker can rotate its leaf certificate.
                try {
                    KeyStore store = KeyStore.getInstance(KeyStore.getDefaultType());
                    store.load(null, null);
                    try (var in = Files.newInputStream(Path.of(caPath))) {
                        for (var cert : CertificateFactory.getInstance("X.509").generateCertificates(in)) {
                            store.setCertificateEntry("ca-" + store.size(), cert);
                        }
                    }
                    if (store.size() == 0) {
                        throw new IllegalArgumentException("Empty mqtt.ca.path certificate file");
                    }
                    var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
                    trust.init(store);
                    transport.sslConfig().trustManagerFactory(trust).applySslConfig();
                } catch (Exception e) {
                    throw new CaConfigurationException("Invalid mqtt.ca.path certificate file: " + caPath, e);
                }
            }
        }

        transport.applyTransportConfig();
        return clientBuilder.buildBlocking();
    }

    private void connectClient(Mqtt3BlockingClient mqttClient) {
        var connectBuilder = mqttClient.connectWith().cleanSession(true);

        if (mqttAuth) {
            connectBuilder
                    .simpleAuth()
                    .username(NotificationMqttTaskModule.MQTT_ADMIN_USERNAME)
                    .password(mqttAdminPassword.getBytes(StandardCharsets.UTF_8))
                    .applySimpleAuth();
        }

        connectBuilder.send();
    }

    // HiveMQ takes over reconnects only after the first successful connection.
    private void retryStartup() {
        if (stopped || startupRecovery == null) return;
        try {
            connectAndStart(1);
            synchronized (this) {
                cancelStartupRecovery();
            }
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            if (!stopped) log.warn("MQTT broker still unavailable: {}", e.getMessage());
        }
    }

    private void cancelStartupRecovery() {
        if (startupRecovery != null) {
            // Let a bounded in-flight handshake finish so we can disconnect a late success.
            startupRecovery.cancel(false);
            startupRecovery = null;
        }
    }

    private void connectAndStart(int maxRetries) throws Exception {
        var mqttClient = buildClient();

        // Retry connection to handle embedded broker startup delay
        for (int attempt = 1; attempt <= maxRetries; attempt++) {
            try {
                if (stopped) return;
                connectClient(mqttClient);
                log.info(
                        "MQTT client connected successfully to {}:{}{}",
                        connectHost,
                        connectPort,
                        isExternal ? " (external)" : " (embedded)");
                break;
            } catch (Exception e) {
                if (attempt < maxRetries) {
                    log.warn(
                            "MQTT connection attempt {} failed, retrying in {}ms: {}",
                            attempt,
                            RETRY_DELAY_MS,
                            e.getMessage());
                    Thread.sleep(RETRY_DELAY_MS);
                } else {
                    throw e;
                }
            }
        }

        // Only publish the connected client if shutdown did not win the race.
        synchronized (this) {
            if (!stopped) {
                if (mqttDelay > 0) {
                    throttledSender.setClient(mqttClient);
                    try {
                        taskRunner.submitTask(throttledSender);
                    } catch (RuntimeException e) {
                        throttledSender.setClient(null);
                        disconnect(mqttClient);
                        throw e;
                    }
                }
                client = mqttClient;
                return;
            }
        }
        disconnect(mqttClient);
    }

    public void shutdown() {
        Mqtt3BlockingClient active;
        synchronized (this) {
            stopped = true;
            cancelStartupRecovery();
            active = client;
            client = null;
        }
        if (active != null) {
            throttledSender.shutdown();
            disconnect(active);
        }
    }

    private static void disconnect(Mqtt3BlockingClient active) {
        try {
            if (active.getState().isConnectedOrReconnect()) active.disconnect();
        } catch (com.hivemq.client.mqtt.exceptions.MqttClientStateException alreadyDisconnected) {
            log.debug("MQTT client disconnected during shutdown", alreadyDisconnected);
        }
    }

    private static final ObjectMapper OBJECT_MAPPER = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();
    private final RateLimiter disconnectWarnings = RateLimiter.create(1.0 / 30);

    static byte[] buildMqttPayload(PushMessage message) throws Exception {
        ObjectNode envelope = OBJECT_MAPPER.createObjectNode();
        envelope.put("messageType", String.valueOf(message.getMessageType()));
        if (message.getPayload() != null) {
            try {
                JsonNode payloadNode = OBJECT_MAPPER.readTree(message.getPayload());
                if (payloadNode == null || payloadNode.isMissingNode()) {
                    envelope.put("payload", message.getPayload());
                } else {
                    envelope.set("payload", payloadNode);
                }
            } catch (Exception invalidJson) {
                envelope.put("payload", message.getPayload());
            }
        }
        return OBJECT_MAPPER.writeValueAsBytes(envelope);
    }

    @Override
    public int send(PushMessage message) {
        return send(message, null);
    }

    int send(PushMessage message, Device target) {
        BiConsumer<String, byte[]> publisher = plugin == null ? connectedPublisher() : corePublisher();
        if (publisher == null) return 0;

        // DB call runs outside any lock — UnsecureDAO is thread-safe
        Device device = target != null ? target : unsecureDAO.getDeviceById(message.getDeviceId());
        if (device == null) {
            return 0;
        }

        byte[] payload;
        try {
            payload = buildMqttPayload(message);
        } catch (Exception e) {
            log.error("Failed to serialize MQTT message {}: {}", message.getMessageType(), e.getMessage(), e);
            return 0;
        }
        String number = device.getOldNumber() == null ? device.getNumber() : device.getOldNumber();

        try {
            publisher.accept(number, payload);
        } catch (Exception e) {
            // A second publish after a lost acknowledgement could repeat a command.
            log.error("Failed to send MQTT message", e);
        }
        return 0;
    }

    // Only JDK types cross the WAR classloader boundary. Resolve again after a core redeploy.
    @SuppressWarnings("unchecked")
    private BiConsumer<String, byte[]> corePublisher() {
        String path = StringUtil.resolveParameter(plugin.getInitParameter("core.context.path"), "/");
        ServletContext core = plugin.getContext(path);
        if (core != null && core.getAttribute(PUBLISHER_ATTRIBUTE) instanceof BiConsumer<?, ?> publisher) {
            return (BiConsumer<String, byte[]>) publisher;
        }
        if (!serverUri.isEmpty() && disconnectWarnings.tryAcquire()) {
            log.warn("Core MQTT publisher unavailable at {}. Check core.context.path and crossContext", path);
        }
        return null;
    }

    public void registerPublisher(ServletContext core) {
        core.setAttribute(PUBLISHER_ATTRIBUTE, (BiConsumer<String, byte[]>) (number, payload) -> {
            var publisher = connectedPublisher();
            if (publisher != null) publisher.accept(number, payload);
        });
    }

    private BiConsumer<String, byte[]> connectedPublisher() {
        Mqtt3BlockingClient localClient = client;
        if (localClient == null || !localClient.getState().isConnected()) {
            if (localClient != null && disconnectWarnings.tryAcquire()) {
                log.warn("MQTT client disconnected (state={}), dropping commands (warnings limited to once per 30 seconds)",
                        localClient.getState());
            }
            return null;
        }
        return (number, payload) -> {
            if (mqttDelay == 0) {
                // HiveMQ Mqtt3BlockingClient is thread-safe; avoid holding monitor across blocking QoS 2 I/O.
                localClient
                        .publishWith()
                        .topic(number)
                        .payload(payload)
                        .qos(MqttQos.EXACTLY_ONCE)
                        .send();
            } else {
                throttledSender.send(new MqttEnvelope(number, payload, MqttQos.EXACTLY_ONCE));
            }
        };
    }
}
