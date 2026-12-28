/*
 *
 * Headwind MDM: Open Source Android MDM Software
 * https://h-mdm.com
 *
 * Copyright (C) 2019 Headwind Solutions LLC (https://h-mdm.com)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *       http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 */

package com.hmdm.guice;

import com.google.inject.Guice;
import com.google.inject.Injector;
import com.google.inject.Module;
import com.google.inject.Stage;
import com.google.inject.servlet.GuiceServletContextListener;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;

import com.hmdm.rest.resource.AlertWebsocketEndpoint;
import com.hmdm.util.BackgroundTaskRunnerService;
import com.hmdm.util.StringUtil;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletContextEvent;

import com.hmdm.guice.module.*;
import com.hmdm.notification.PushSenderMqtt;
import com.hmdm.notification.guice.module.*;
import com.hmdm.plugin.PluginJarList;
import com.hmdm.plugin.PluginTaskModule;
import com.hmdm.plugin.guice.module.PluginPlatformLiquibaseModule;
import com.hmdm.plugin.guice.module.PluginPlatformPersistenceModule;
import com.hmdm.plugin.guice.module.PluginPlatformTaskModule;
import com.hmdm.plugin.guice.module.PluginPlatformRestModule;

public final class Initializer extends GuiceServletContextListener {
    private static final Logger log = LoggerFactory.getLogger(Initializer.class);
    private ServletContext context;
    private Injector injector;
    private final List<Runnable> taskShutdowns = new ArrayList<>();

    private static void configureLogging(String location) {
        if (!(org.slf4j.LoggerFactory.getILoggerFactory() instanceof ch.qos.logback.classic.LoggerContext logs)) {
            return;
        }
        var config = Initializer.class.getResource("/logback.xml");
        try {
            String resolved = StringUtil.resolveParameter(location, null);
            if (resolved != null) {
                var path = resolved.startsWith("file:")
                        ? java.nio.file.Path.of(java.net.URI.create(resolved))
                        : java.nio.file.Path.of(resolved);
                if (java.nio.file.Files.isReadable(path)) {
                    config = path.toUri().toURL();
                } else {
                    System.err.println("Configured logback.config is not readable, using bundled logback.xml: " + resolved);
                }
            }
            loadLogging(logs, config);
        } catch (Exception e) {
            System.err.println("Could not load logback.config, using bundled logback.xml: " + e);
            try {
                loadLogging(logs, Initializer.class.getResource("/logback.xml"));
            } catch (Exception fallback) {
                throw new IllegalStateException("Failed to initialize logging", fallback);
            }
        }
    }

    private static void loadLogging(ch.qos.logback.classic.LoggerContext logs, java.net.URL config)
            throws ch.qos.logback.core.joran.spi.JoranException {
        var configurator = new ch.qos.logback.classic.joran.JoranConfigurator();
        configurator.setContext(logs);
        logs.reset();
        configurator.doConfigure(config);
    }

    public Initializer() {
    }

    protected Injector getInjector() {
        try {
            this.injector = Guice.createInjector(Stage.PRODUCTION, this.getModules());
            AlertWebsocketEndpoint.AppInjectorProvider.setInjector(this.injector);
        } catch (Exception e) {
            log.error("Guice injector initialization failed", e);
            onInitializationCompletion(e);
        }
        return injector;
    }

    private void onInitializationCompletion(Throwable failure) {
        String path = StringUtil.resolveParameter(context.getInitParameter("initialization.completion.signal.file"), "");
        if (path.isEmpty()) return;
        try {
            writeSignal(Path.of(path).toAbsolutePath(), failure);
        } catch (IOException | java.nio.file.InvalidPathException e) {
            log.error("Cannot publish initialization signal at {}", path, e);
        }
    }

    static void writeSignal(Path signal, Throwable failure) throws IOException {
        if (Files.exists(signal, LinkOption.NOFOLLOW_LINKS)) return;
        // Installers read the file as soon as it appears.
        Path staged = Files.createTempFile(signal.getParent(), ".hmdm-init-", ".tmp");
        try {
            if (failure == null) {
                Files.writeString(staged, "OK");
            } else {
                var error = new StringWriter();
                failure.printStackTrace(new PrintWriter(error));
                Files.writeString(staged, error.toString());
            }
            Files.move(staged, signal, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(staged);
        }
    }

    public void contextInitialized(ServletContextEvent servletContextEvent) {
        this.context = servletContextEvent.getServletContext();

        configureLogging(context.getInitParameter("logback.config"));

        super.contextInitialized(servletContextEvent);

        if (this.injector == null) {
            return;
        }
        try {
            AlertWebsocketEndpoint.start();
            initTasks();
            log.info("Application initialization was successful");
            onInitializationCompletion(null);
        } catch (RuntimeException | Error failure) {
            log.error("Application initialization failed", failure);
            onInitializationCompletion(failure);
            try {
                contextDestroyed(servletContextEvent);
            } catch (RuntimeException | Error cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        }
    }

    @Override
    public void contextDestroyed(ServletContextEvent servletContextEvent) {
        // Retain the exact instances started by this context; Guice lookups here can
        // otherwise create new services while the old workers continue running.
        for (Runnable shutdown : taskShutdowns.reversed()) {
            try {
                shutdown.run();
            } catch (Exception e) {
                log.error("Error shutting down application task", e);
            }
        }
        taskShutdowns.clear();
        AlertWebsocketEndpoint.stop();
        super.contextDestroyed(servletContextEvent);
    }

    private List<Module> getModules() {
        Injector baseInjector = Guice.createInjector(new PluginPlatformPersistenceModule(this.context));
        PluginPlatformRestModule pluginPlatformRestModule;
        try {
            pluginPlatformRestModule = baseInjector.getInstance(PluginPlatformRestModule.class);
        } finally {
            try {
                javax.sql.DataSource ds = baseInjector.getInstance(javax.sql.DataSource.class);
                if (ds instanceof org.apache.ibatis.datasource.pooled.PooledDataSource pooled) {
                    pooled.forceCloseAll();
                }
            } catch (Exception ignored) {
                // No pooled datasource bound in temporary injector
            }
        }

        List<Module> modules = new LinkedList<>();
        modules.add(new PersistenceModule(this.context));
        modules.add(new LiquibaseModule(this.context));
        modules.add(new ConfigureModule(this.context));
        modules.add(new MainRestModule());
        modules.add(new PublicRestModule());
        modules.add(new PrivateRestModule());
        // Applies InternalIPFilter (local callers only, no proxied requests) to /rest/internal/*
        modules.add(new InternalRestModule());
        modules.add(new NotificationPersistenceModule(this.context));
        modules.add(new NotificationLiquibaseModule(this.context));
        modules.add(new NotificationRestModule());
        modules.add(new NotificationEngineSelectorModule());
        modules.add(new NotificationMqttConfigModule(this.context));
        modules.add(new PluginPlatformPersistenceModule(this.context));
        modules.add(new PluginPlatformLiquibaseModule(this.context));
        modules.add(pluginPlatformRestModule);

        PluginJarList.init(this.context);

        modules.addAll(PluginJarList.getPluginJarModules());

        return modules;
    }

    private void initTasks() {
        final BackgroundTaskRunnerService taskRunner = this.injector.getInstance(BackgroundTaskRunnerService.class);
        taskShutdowns.add(taskRunner::shutdown);

        final NotificationTaskModule notificationTaskModule = this.injector.getInstance(NotificationTaskModule.class);
        taskShutdowns.add(notificationTaskModule::shutdown);
        notificationTaskModule.init();

        final NotificationMqttTaskModule notificationMqttTaskModule = this.injector.getInstance(NotificationMqttTaskModule.class);
        taskShutdowns.add(notificationMqttTaskModule::shutdown);
        notificationMqttTaskModule.init();
        injector.getInstance(PushSenderMqtt.class).registerPublisher(context);
        taskShutdowns.add(() -> context.removeAttribute(PushSenderMqtt.PUBLISHER_ATTRIBUTE));

        final PluginPlatformTaskModule pluginPlatformTaskModule = this.injector.getInstance(PluginPlatformTaskModule.class);
        pluginPlatformTaskModule.init();

        final List<Class<? extends PluginTaskModule>> pluginTaskModules = PluginJarList.getPluginTaskModules();
        if (pluginTaskModules != null) {
            pluginTaskModules.forEach(clazz -> {
                try {
                    final PluginTaskModule pluginTaskModule = this.injector.getInstance(clazz);
                    pluginTaskModule.init();
                } catch (Exception e) {
                    log.error("Failed to initialize plugin task module {}", clazz.getName(), e);
                }
            });
        }

        final EventListenerModule eventListenerModule = this.injector.getInstance(EventListenerModule.class);
        taskShutdowns.add(eventListenerModule::shutdown);
        eventListenerModule.init();

        final StartupTaskModule startupTaskModule = this.injector.getInstance(StartupTaskModule.class);
        startupTaskModule.init();
    }
}
