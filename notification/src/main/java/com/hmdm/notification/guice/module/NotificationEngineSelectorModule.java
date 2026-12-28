package com.hmdm.notification.guice.module;

import com.google.inject.AbstractModule;
import com.google.inject.name.Names;
import com.hmdm.notification.PushSender;
import com.hmdm.notification.PushSenderMqtt;
import com.hmdm.notification.PushSenderPolling;
import jakarta.servlet.ServletContext;

public class NotificationEngineSelectorModule extends AbstractModule {
    private final ServletContext plugin;

    public NotificationEngineSelectorModule() {
        this(null);
    }

    public NotificationEngineSelectorModule(ServletContext plugin) {
        this.plugin = plugin;
    }

    @Override
    protected void configure() {
        if (plugin != null) {
            bind(ServletContext.class).annotatedWith(Names.named("notification.plugin")).toInstance(plugin);
        }
        bind(PushSender.class)
                .annotatedWith(Names.named("Polling"))
                .to(PushSenderPolling.class);
        bind(PushSender.class)
                .annotatedWith(Names.named("MQTT"))
                .to(PushSenderMqtt.class);
    }
}
