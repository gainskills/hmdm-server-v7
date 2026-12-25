package com.hmdm.notification.guice.module;

import com.google.inject.AbstractModule;
import com.google.inject.name.Names;
import com.hmdm.notification.DeviceMqttUrl;
import com.hmdm.util.StringUtil;

import jakarta.servlet.ServletContext;
import java.security.SecureRandom;
import java.util.HexFormat;

public class NotificationMqttConfigModule extends AbstractModule {

    /**
     * <p>A context for module execution.</p>
     */
    private final ServletContext context;

    /**
     * <p>Constructs new <code>NotificationMqttConfigModule</code> instance.</p>
     */
    public NotificationMqttConfigModule(ServletContext context) {
        this.context = context;
    }

    private String setting(String name, String fallback) {
        return StringUtil.resolveParameter(context.getInitParameter(name), fallback);
    }

    @Override
    protected void configure() {
        String configured = setting("mqtt.server.uri", "");
        // Older deployments use internal host:port addresses that devices cannot resolve.
        boolean shared = configured.contains("://");
        String serverUri = configured.isEmpty() ? "" :
                DeviceMqttUrl.normalize(shared ? configured : "tcp://" + configured);
        String deviceUri = setting("mqtt.device.uri", shared ? serverUri : "");
        bindConstant().annotatedWith(Names.named("mqtt.server.uri")).to(serverUri);
        bindConstant().annotatedWith(Names.named("mqtt.device.uri"))
                .to(deviceUri.isEmpty() ? "" : DeviceMqttUrl.normalize(deviceUri, "mqtt.device.uri"));
        for (String key : new String[]{"mqtt.bind.host", "mqtt.ca.path", "ssl.pem.key.path", "ssl.pem.cert.path", "ssl.pem.config.path"}) {
            bindConstant().annotatedWith(Names.named(key)).to(setting(key, ""));
        }
        String external = setting("mqtt.external", "0");
        if (!"0".equals(external) && !"1".equals(external)
                && !"true".equalsIgnoreCase(external) && !"false".equalsIgnoreCase(external)) {
            addError("Invalid mqtt.external. Use 0, 1, true or false.");
        }
        bindConstant().annotatedWith(Names.named("mqtt.external")).to(external);
        bindConstant().annotatedWith(Names.named("mqtt.client.tag")).to(setting("mqtt.client.tag", ""));

        String mqttAuthTag = setting("mqtt.auth", "");
        boolean authenticated = mqttAuthTag.equals("1") || mqttAuthTag.equalsIgnoreCase("true");
        bindConstant().annotatedWith(Names.named("mqtt.auth")).to(authenticated);

        String mqttAdminPassword = context.getInitParameter("mqtt.admin.password");
        if (mqttAdminPassword == null || mqttAdminPassword.isBlank()
                || "${mqtt.admin.password}".equals(mqttAdminPassword)) {
            if (authenticated && !serverUri.isEmpty() && ("1".equals(external) || "true".equalsIgnoreCase(external))) {
                addError("mqtt.admin.password is required for authenticated external MQTT");
            }
            // The embedded broker and publisher receive the same per-injector credential.
            byte[] secret = new byte[24];
            new SecureRandom().nextBytes(secret);
            mqttAdminPassword = HexFormat.of().formatHex(secret);
        }
        this.bindConstant().annotatedWith(Names.named("mqtt.admin.password")).to(mqttAdminPassword);

        String mqttDelayTag = setting("mqtt.message.delay", "");
        long mqttDelay = 0;
        if (!mqttDelayTag.isEmpty()) {
            try {
                mqttDelay = Math.max(0, Long.parseLong(mqttDelayTag));
            } catch (NumberFormatException ignored) {
                mqttDelay = 0;
            }
        }
        this.bindConstant().annotatedWith(Names.named("mqtt.message.delay")).to(mqttDelay);

        String pollTimeoutTag = setting("polling.timeout", "");
        long pollTimeout = 60;
        if (!pollTimeoutTag.isEmpty()) {
            try {
                pollTimeout = Math.max(1, Long.parseLong(pollTimeoutTag));
            } catch (NumberFormatException ignored) {
                pollTimeout = 60;
            }
        }
        this.bindConstant().annotatedWith(Names.named("polling.timeout")).to(pollTimeout);

    }
}
