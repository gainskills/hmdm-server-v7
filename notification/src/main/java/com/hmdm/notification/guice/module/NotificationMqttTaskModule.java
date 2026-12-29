package com.hmdm.notification.guice.module;

import com.hmdm.notification.PushSenderMqtt;
import com.hmdm.util.CryptoUtil;
import com.hmdm.util.StringUtil;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import org.apache.activemq.artemis.api.core.TransportConfiguration;
import org.apache.activemq.artemis.core.config.Configuration;
import org.apache.activemq.artemis.core.config.impl.ConfigurationImpl;
import org.apache.activemq.artemis.core.remoting.impl.netty.NettyAcceptorFactory;
import org.apache.activemq.artemis.core.security.CheckType;
import org.apache.activemq.artemis.core.security.Role;
import org.apache.activemq.artemis.core.server.embedded.EmbeddedActiveMQ;
import org.apache.activemq.artemis.core.settings.impl.AddressSettings;
import org.apache.activemq.artemis.spi.core.protocol.RemotingConnection;
import org.apache.activemq.artemis.spi.core.security.ActiveMQSecurityManager3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * MQTT notification task module using ActiveMQ Artemis. Provides embedded MQTT broker functionality for push notifications.
 *
 * <p>A single broker belongs to each application injector. {@code Initializer} retains this instance for {@link #shutdown()} when the servlet context
 * is destroyed.</p>
 */
@Singleton
public class NotificationMqttTaskModule {

    private final String bindHost;
    private String serverUri;
    private String mqttExternal;
    private boolean mqttAuth;
    private String mqttAdminPassword;
    private String sslPemKeyPath;
    private String sslPemCertPath;
    private String sslPemConfigPath;
    private String hashSecret;
    private EmbeddedActiveMQ embeddedBroker;
    private PushSenderMqtt pushSender;
    private static final Logger log = LoggerFactory.getLogger(NotificationMqttTaskModule.class);
    public static final String MQTT_USERNAME = "hmdm";
    public static final String MQTT_ADMIN_USERNAME = "admin";
    static final Set<CheckType> MQTT_USER_PERMISSIONS = EnumSet.of(
            CheckType.CONSUME,
            CheckType.CREATE_ADDRESS,
            CheckType.CREATE_DURABLE_QUEUE,
            CheckType.CREATE_NON_DURABLE_QUEUE,
            CheckType.DELETE_DURABLE_QUEUE,
            CheckType.DELETE_NON_DURABLE_QUEUE);

    @Inject
    public NotificationMqttTaskModule(
            @Named("mqtt.server.uri") String serverUri,
            @Named("mqtt.external") String mqttExternal,
            @Named("mqtt.bind.host") String bindHost,
            @Named("mqtt.auth") boolean mqttAuth,
            @Named("mqtt.admin.password") String mqttAdminPassword,
            @Named("ssl.pem.key.path") String sslPemKeyPath,
            @Named("ssl.pem.cert.path") String sslPemCertPath,
            @Named("ssl.pem.config.path") String sslPemConfigPath,
            @Named("hash.secret") String hashSecret,
            PushSenderMqtt pushSender) {
        this.serverUri = serverUri;
        this.bindHost = bindHost;
        this.mqttExternal = mqttExternal;
        this.pushSender = pushSender;
        this.mqttAuth = mqttAuth;
        this.mqttAdminPassword = mqttAdminPassword;
        this.sslPemKeyPath = sslPemKeyPath;
        this.sslPemCertPath = sslPemCertPath;
        this.sslPemConfigPath = sslPemConfigPath;
        this.hashSecret = hashSecret;
    }

    /**
     * Validates PEM cert config when SSL is requested. Fail-closed: throws {@link IllegalStateException} if paths are missing or half-configured, so
     * startup aborts rather than silently using stale or missing certificate material.
     */
    static void requirePemPaths(String pemKeyPath, String pemCertPath) {
        boolean keySet = isConfigured(pemKeyPath);
        boolean certSet = isConfigured(pemCertPath);
        if (keySet && certSet) {
            return;
        }
        if (keySet != certSet) {
            throw new IllegalStateException("ssl.pem.key.path and ssl.pem.cert.path must be set together");
        }
        throw new IllegalStateException(
                "MQTT SSL requested but ssl.pem.key.path and ssl.pem.cert.path are not configured");
    }

    /**
     * A config value counts as "set" only if it is non-empty and is not an unresolved Maven filter placeholder (e.g. a literal "${ssl.pem.key.path}"
     * left in a filtered context.xml when build.properties omits the key). Treating placeholders as unset stops a filtered context.xml from
     * accidentally selecting PEM mode.
     */
    static boolean isConfigured(String v) {
        return StringUtil.isConfigured(v);
    }

    private static boolean constantTimeEquals(String expected, String actual) {
        if (expected == null || actual == null) {
            return false;
        }
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                actual.getBytes(StandardCharsets.UTF_8));
    }

    static boolean isAllowedDeviceTopic(String address, RemotingConnection connection) {
        if (connection == null || address == null || address.isEmpty()) {
            return false;
        }
        String clientId = connection.getClientID();
        if (clientId == null || clientId.isBlank()) {
            return false;
        }
        if (containsWildcard(clientId) || containsWildcard(address)) {
            return false;
        }
        // Artemis translates MQTT '/' to '.' internally when matching addresses; support exact match
        // and '/' -> '.' normalized match so device IDs behave consistently with Mosquitto's "pattern read %c".
        return clientId.equals(address) || clientId.replace('/', '.').equals(address);
    }

    private static boolean containsWildcard(String value) {
        return value.indexOf('#') >= 0 || value.indexOf('+') >= 0 || value.indexOf('*') >= 0;
    }

    private static boolean isSslScheme(URI uri) {
        return "ssl".equals(uri.getScheme());
    }

    public void init() {
        if (!initBrokerService()) {
            return;
        }
        try {
            pushSender.init();
        } catch (RuntimeException e) {
            shutdown();
            throw e;
        }
    }

    private boolean initBrokerService() {
        if (serverUri == null || serverUri.isEmpty()) {
            log.info("MQTT service not initialized (parameter mqtt.server.uri not set)");
            return false;
        }
        if ("1".equals(mqttExternal) || "true".equalsIgnoreCase(mqttExternal)) {
            log.info("MQTT service not started, use external MQTT server {}", serverUri);
            return true;
        }

        // Tracked outside the try so the catch can enforce fail-closed when SSL was requested.
        boolean useSSL = false;
        try {
            // Parse protocol, host and port using URI for IPv6 safety
            URI uri = URI.create(serverUri);
            useSSL = isSslScheme(uri);
            int port = uri.getPort() > 0 ? uri.getPort() : (useSSL ? 8883 : 1883);

            // Create Artemis configuration programmatically
            Configuration config = new ConfigurationImpl();
            config.setPersistenceEnabled(false);
            config.setJMXManagementEnabled(false);
            config.setSecurityEnabled(mqttAuth);

            // Preserve the existing listener boundary unless an explicit bind address is supplied.
            Map<String, Object> acceptorParams = new HashMap<>();
            acceptorParams.put("host", bindHost.isBlank() ? uri.getHost() : bindHost);
            acceptorParams.put("port", port);
            acceptorParams.put("protocols", "MQTT");
            // Artemis allows 1.5 times the keepalive: 16 minutes, one minute beyond the longest launcher interval.
            acceptorParams.put("serverKeepAlive", 640);

            // Configure SSL if requested. Fail-closed: config errors throw IllegalStateException,
            // which propagates (see catch below) and aborts startup rather than silently skipping the broker.
            if (useSSL) {
                requirePemPaths(sslPemKeyPath, sslPemCertPath);
                requireReadable(sslPemKeyPath, "ssl.pem.key.path");
                requireReadable(sslPemCertPath, "ssl.pem.cert.path");
                String catalinaBase = System.getProperty("catalina.base");
                Path defaultDir = catalinaBase != null && !catalinaBase.isBlank()
                        ? Path.of(catalinaBase, "temp")
                        : Path.of(System.getProperty("java.io.tmpdir"));
                String pemCfgPath = !isConfigured(sslPemConfigPath)
                        ? defaultDir.resolve("hmdm-mqtt-" + port + ".pemcfg").toString()
                        : sslPemConfigPath;
                writePemCfg(pemCfgPath, sslPemKeyPath, sslPemCertPath);

                acceptorParams.put("sslEnabled", true);
                acceptorParams.put("keyStoreType", "PEMCFG");
                acceptorParams.put("keyStorePath", pemCfgPath);
                acceptorParams.put("sslAutoReload", true);

                log.info("Configuring MQTT broker SSL in PEM mode (auto-reload enabled), pemcfg: {}", pemCfgPath);
            }

            TransportConfiguration mqttAcceptor = new TransportConfiguration(
                    NettyAcceptorFactory.class.getName(), acceptorParams, useSSL ? "mqtt-ssl" : "mqtt");
            config.addAcceptorConfiguration(mqttAcceptor);

            // Configure address settings for MQTT topics
            AddressSettings addressSettings = new AddressSettings();
            addressSettings.setAutoCreateAddresses(true);
            addressSettings.setAutoCreateQueues(true);
            config.addAddressSetting("#", addressSettings);

            // Create and start embedded broker
            embeddedBroker = new EmbeddedActiveMQ();
            embeddedBroker.setConfiguration(config);

            // Configure security if authentication is enabled
            if (mqttAuth) {
                final String userPassword = CryptoUtil.getSHA1String(MQTT_USERNAME + hashSecret);
                final String adminPassword = this.mqttAdminPassword;

                embeddedBroker.setSecurityManager(new ActiveMQSecurityManager3() {
                    @Override
                    public String validateUser(String user, String password, RemotingConnection connection) {
                        if (MQTT_USERNAME.equals(user) && constantTimeEquals(userPassword, password)) {
                            return user;
                        }
                        if (MQTT_ADMIN_USERNAME.equals(user) && constantTimeEquals(adminPassword, password)) {
                            return user;
                        }
                        return null;
                    }

                    @Override
                    public String validateUserAndRole(
                            String user,
                            String password,
                            Set<Role> roles,
                            CheckType checkType,
                            String address,
                            RemotingConnection connection) {
                        // First validate user credentials
                        String validatedUser = validateUser(user, password, connection);
                        if (validatedUser == null) {
                            return null;
                        }
                        // Admin can do anything
                        if (MQTT_ADMIN_USERNAME.equals(user)) {
                            return user;
                        }
                        // Regular devices may subscribe/consume only their own device topic (matching client ID),
                        // never wildcards, other devices' topics, or publish/manage broker addresses.
                        if (MQTT_USERNAME.equals(user)) {
                            return MQTT_USER_PERMISSIONS.contains(checkType)
                                    && isAllowedDeviceTopic(address, connection)
                                    ? user : null;
                        }
                        return null;
                    }

                    @Override
                    public boolean validateUser(String user, String password) {
                        return validateUser(user, password, null) != null;
                    }

                    @Override
                    public boolean validateUserAndRole(
                            String user, String password, Set<Role> roles, CheckType checkType) {
                        return validateUserAndRole(user, password, roles, checkType, null, null) != null;
                    }
                });
            }

            embeddedBroker.start();
            log.info("Artemis MQTT notification service started at {}", serverUri);

        } catch (IllegalStateException e) {
            // SSL/config error (bad or half-configured SSL, unreadable cert material, pemcfg write
            // failure): fail closed — propagate so the servlet context fails to start rather than
            // silently skipping the broker.
            shutdown();
            throw e;
        } catch (Exception e) {
            shutdown();
            if (useSSL) {
                // SSL was requested but the broker failed to start (e.g. Artemis rejected a readable
                // but invalid PEM). Fail closed — abort startup rather than silently running no TLS.
                throw new IllegalStateException(
                        "MQTT SSL broker failed to start (SSL requested but cert/config rejected): " + e.getMessage(),
                        e);
            }
            log.error("Failed to create Artemis MQTT broker service: {}", e.getMessage(), e);
            return false;
        }
        return true;
    }

    /** Fail-closed guard: the configured cert material must exist and be readable, else abort startup. */
    private static void requireReadable(String path, String what) {
        if (path == null || path.isEmpty() || !Files.isReadable(Path.of(path))) {
            throw new IllegalStateException("MQTT SSL requested but " + what + " is missing or unreadable: " + path);
        }
    }

    /**
     * Writes the Artemis PEMCFG file referencing the certbot PEM key + cert chain. The temp file is created in the target directory (same filesystem)
     * then atomically moved into place; a write failure is fatal ({@link IllegalStateException}) so startup aborts rather than serving no or stale
     * TLS.
     *
     * <p>Note this needs write permission on the CONTAINING DIRECTORY, not merely on the file, which is why the pemcfg is configured to live under a
     * Tomcat-owned runtime directory rather than beside the root-owned keys.</p>
     */
    private static String escapePemCfgValue(String value, String what) {
        if (value == null || value.isEmpty() || value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0 || value.indexOf('\0') >= 0) {
            throw new IllegalStateException("Invalid MQTT PEM path for " + what);
        }
        StringBuilder escaped = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\\') {
                escaped.append("\\\\");
            } else if (i == 0 && (c == ' ' || c == '\t' || c == '\f')) {
                escaped.append('\\').append(c);
            } else {
                escaped.append(c);
            }
        }
        return escaped.toString();
    }

    static void writePemCfg(String pemCfgPath, String keyPath, String certPath) {
        String content = "source.key=" + escapePemCfgValue(keyPath, "ssl.pem.key.path")
                + "\nsource.cert=" + escapePemCfgValue(certPath, "ssl.pem.cert.path") + "\n";
        Path tmp = null;
        boolean moved = false;
        try {
            Path target = Path.of(pemCfgPath);
            if (Files.exists(target) && (Files.isSameFile(target, Path.of(keyPath))
                    || Files.isSameFile(target, Path.of(certPath)))) {
                throw new IllegalStateException("ssl.pem.config.path must differ from the TLS key and certificate");
            }
            Path dir = target.toAbsolutePath().getParent();
            Files.createDirectories(dir);
            tmp = Files.createTempFile(dir, "hmdm-mqtt", ".pemcfg");
            Files.writeString(tmp, content, StandardCharsets.UTF_8);
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
            moved = true;
        } catch (IOException e) {
            throw new IllegalStateException("Failed to write MQTT pemcfg at " + pemCfgPath, e);
        } finally {
            if (tmp != null && !moved) {
                try {
                    Files.deleteIfExists(tmp);
                } catch (IOException ignored) {
                    // Best-effort cleanup of temp file on failure.
                }
            }
        }
    }

    /**
     * Stops the embedded broker on shutdown.
     */
    public synchronized void shutdown() {
        try {
            pushSender.shutdown();
        } catch (Exception e) {
            log.warn("MQTT publisher shutdown failed", e);
        }
        EmbeddedActiveMQ broker = embeddedBroker;
        embeddedBroker = null;
        if (broker != null) {
            try {
                broker.stop();
                log.info("Artemis MQTT notification service stopped");
            } catch (Exception e) {
                log.error("Error stopping Artemis broker: {}", e.getMessage(), e);
            }
        }
    }
}
