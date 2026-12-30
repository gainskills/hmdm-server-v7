package com.hmdm.notification.guice.module;

import com.google.inject.AbstractModule;
import com.google.inject.name.Names;
import com.hmdm.util.PasswordUtil;
import org.apache.activemq.broker.BrokerService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.servlet.ServletContext;

public class NotificationMqttConfigModule extends AbstractModule {

    private static final Logger log = LoggerFactory.getLogger(NotificationMqttConfigModule.class);

    /**
     * <p>A context for module execution.</p>
     */
    private final ServletContext context;

    /**
     * <p>Constructs new <code>PhotoConfigModule</code> instance. This implementation does nothing.</p>
     */
    public NotificationMqttConfigModule(ServletContext context) {
        this.context = context;
    }

    /**
     * <p>Configures the environment.</p>
     */
    protected void configure() {
        String serverUri = context.getInitParameter("mqtt.server.uri");
        if (serverUri == null) {
            serverUri = "";
        }
        this.bindConstant().annotatedWith(Names.named("mqtt.server.uri")).to(serverUri);

        String mqttExternal = context.getInitParameter("mqtt.external");
        if (mqttExternal == null || "".equals(mqttExternal)) {
            mqttExternal = "0";
        }
        this.bindConstant().annotatedWith(Names.named("mqtt.external")).to(mqttExternal);

        String mqttClientTag = context.getInitParameter("mqtt.client.tag");
        if (mqttClientTag == null) {
            mqttClientTag = "";
        }
        this.bindConstant().annotatedWith(Names.named("mqtt.client.tag")).to(mqttClientTag);

        String mqttAuthTag = this.context.getInitParameter("mqtt.auth");
        this.bindConstant().annotatedWith(Names.named("mqtt.auth")).to(
                mqttAuthTag != null && (mqttAuthTag.equals("1") || mqttAuthTag.equalsIgnoreCase("true"))
        );

        String mqttAdminPassword = context.getInitParameter("mqtt.admin.password");
        boolean external = mqttExternal.equals("1") || mqttExternal.equalsIgnoreCase("true");
        if (!external && (mqttAdminPassword == null || mqttAdminPassword.isEmpty())) {
            // The embedded broker and its only admin client run in this application,
            // so a random password generated at each start is sufficient
            mqttAdminPassword = PasswordUtil.generateToken();
        } else if (mqttAdminPassword == null) {
            // Legacy default, kept to avoid breaking existing setups with an external broker
            log.warn("mqtt.admin.password is not set, using the insecure default password for the external MQTT server. " +
                    "Please change the password on the MQTT server and set mqtt.admin.password");
            mqttAdminPassword = "dd3V5YDkrX";
        }
        this.bindConstant().annotatedWith(Names.named("mqtt.admin.password")).to(mqttAdminPassword);

        String mqttDelayTag = this.context.getInitParameter("mqtt.message.delay");
        long mqttDelay = 0;
        try {
            if (mqttDelayTag != null) {
                mqttDelay = Long.parseLong(mqttDelayTag);
            }
        } catch (NumberFormatException e) {
            e.printStackTrace();
        }
        this.bindConstant().annotatedWith(Names.named("mqtt.message.delay")).to(mqttDelay);

        String pollTimeoutTag = this.context.getInitParameter("polling.timeout");
        long pollTimeout = 60;
        try {
            if (pollTimeoutTag != null) {
                pollTimeout = Long.parseLong(pollTimeoutTag);
            }
        } catch (NumberFormatException e) {
            e.printStackTrace();
        }
        this.bindConstant().annotatedWith(Names.named("polling.timeout")).to(pollTimeout);

    }
}
