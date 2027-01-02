package com.hmdm.guice;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import com.google.inject.Guice;
import com.google.inject.Injector;
import com.google.inject.Module;
import com.google.inject.Stage;
import com.google.inject.servlet.GuiceFilter;
import com.google.inject.servlet.ServletModule;
import com.hmdm.event.EventService;
import com.hmdm.guice.module.EventListenerModule;
import com.hmdm.guice.module.ConfigureModule;
import com.hmdm.guice.module.MainRestModule;
import com.hmdm.guice.module.StartupTaskModule;
import com.hmdm.notification.PushSenderMqtt;
import com.hmdm.persistence.UnsecureDAO;
import com.hmdm.plugin.guice.module.PluginPlatformTaskModule;
import com.hmdm.plugin.PluginJarList;
import com.hmdm.persistence.mapper.DeviceMapper;
import com.hmdm.service.DeviceStatusService;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import com.hmdm.notification.guice.module.NotificationMqttTaskModule;
import com.hmdm.notification.guice.module.NotificationTaskModule;
import com.hmdm.rest.resource.AlertWebsocketEndpoint;
import com.hmdm.util.BackgroundTaskRunnerService;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletContextEvent;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class InitializerShutdownTest {
    @Test
    void rejectedUpdatesCoalesceIntoOneFollowUpScan() throws Exception {
        var devices = mock(DeviceMapper.class);
        var runner = mock(BackgroundTaskRunnerService.class);
        doThrow(new java.util.concurrent.RejectedExecutionException()).when(runner).submitTask(any());
        var events = new EventService(runner);
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(devices.getDeviceIdsAfter(0)).thenAnswer(call -> {
            started.countDown();
            release.await(5, TimeUnit.SECONDS);
            return List.of();
        });
        var module = new EventListenerModule(events, devices, mock(DeviceStatusService.class));
        try {
            module.init();
            assertTrue(started.await(5, TimeUnit.SECONDS));
            events.fireEvent(new com.hmdm.event.ConfigurationUpdatedEvent(30));
            events.fireEvent(new com.hmdm.event.DeviceInfoUpdatedEvent(7));
            assertTrue(events.pendingStatuses().isEmpty());
            assertTrue(events.isScanningStatuses());
            release.countDown();
            verify(devices, timeout(5000).times(2)).getDeviceIdsAfter(0);
        } finally {
            release.countDown();
            module.shutdown();
        }
        verify(devices, times(2)).getDeviceIdsAfter(0);
    }

    @Test
    void shutdownStopsRecalculationEvenIfServiceConsumesInterrupt() throws Exception {
        var devices = mock(DeviceMapper.class);
        var statuses = mock(DeviceStatusService.class);
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(devices.getDeviceIdsAfter(0)).thenReturn(List.of(1, 2));
        doAnswer(call -> {
            started.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                // Model a service that clears the interrupt while unwinding.
            }
            return null;
        }).when(statuses).recalcDeviceStatuses(org.mockito.ArgumentMatchers.eq(1), org.mockito.ArgumentMatchers.any());
        var module = new EventListenerModule(mock(EventService.class), devices, statuses);
        try {
            module.init();
            assertTrue(started.await(5, TimeUnit.SECONDS));
        } finally {
            module.shutdown();
            release.countDown();
        }
        verify(statuses, never()).recalcDeviceStatuses(org.mockito.ArgumentMatchers.eq(2), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void failedInjectorDoesNotStartConsumer() {
        var initializer = spy(new Initializer());
        doThrow(new IllegalStateException("injector failed")).when(initializer).getInjector();
        var event = new ServletContextEvent(mock(ServletContext.class));
        try (var alerts = mockStatic(AlertWebsocketEndpoint.class);
             var logging = mockStatic(LoggerFactory.class, CALLS_REAL_METHODS)) {
            logging.when(LoggerFactory::getILoggerFactory).thenReturn(new org.slf4j.helpers.NOPLoggerFactory());
            assertThrows(IllegalStateException.class, () -> initializer.contextInitialized(event));
            alerts.verify(AlertWebsocketEndpoint::start, never());
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void stopsRetainedTasksInReverseOrderEvenWhenOneFails() throws Exception {
        Initializer initializer = new Initializer();
        var field = Initializer.class.getDeclaredField("taskShutdowns");
        field.setAccessible(true);
        List<Runnable> shutdowns = (List<Runnable>) field.get(initializer);
        List<Integer> calls = new ArrayList<>();
        shutdowns.add(() -> calls.add(1));
        shutdowns.add(() -> {
            calls.add(2);
            throw new IllegalStateException("test failure");
        });
        shutdowns.add(() -> calls.add(3));
        var event = new ServletContextEvent(mock(ServletContext.class));
        AlertWebsocketEndpoint.AppInjectorProvider.setInjector(mock(Injector.class));
        initializer.contextDestroyed(event);
        assertNull(AlertWebsocketEndpoint.AppInjectorProvider.getInjector());
        var configurator = new AlertWebsocketEndpoint.Configurator();
        var failure = assertThrows(InstantiationException.class,
                () -> configurator.getEndpointInstance(AlertWebsocketEndpoint.class));
        assertEquals("Application is not initialized", failure.getMessage());
        initializer.contextDestroyed(event);
        assertEquals(List.of(3, 2, 1), calls);
    }

    @AfterEach
    void destroyServletPipeline() {
        // These tests share a classloader and have no Tomcat to destroy the filter.
        new GuiceFilter().destroy();
    }

    @Test
    void signalPublicationDoesNotFollowDanglingLinks(@TempDir Path directory) throws Exception {
        Path target = directory.resolve("unrelated");
        Path signal = Files.createSymbolicLink(directory.resolve("install.flag"), target);
        Initializer.writeSignal(signal, null);
        assertFalse(Files.exists(target));
        Files.delete(signal);
        Initializer.writeSignal(signal, null);
        assertEquals("OK", Files.readString(signal));
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://admin.example.com", "https://admin.example.com/path", "${PRIMARY},${SECONDARY}"})
    void corsConfigurationIsValidatedBeforeStartupSuccess(String origins, @TempDir Path directory) throws Exception {
        Path signal = directory.resolve("install.flag");
        var context = mock(ServletContext.class);
        when(context.getInitParameter("cors.allowed.origins")).thenReturn(origins);
        when(context.getInitParameter("initialization.completion.signal.file")).thenReturn(signal.toString());
        var initializer = spy(new Initializer());
        doAnswer(call -> {
            var injector = Guice.createInjector(Stage.PRODUCTION, new ConfigureModule(context),
                    new MainRestModule(), new ServletModule() {
                        @Override protected void configureServlets() {
                            bind(UnsecureDAO.class).toInstance(mock(UnsecureDAO.class));
                            bind(BackgroundTaskRunnerService.class).toInstance(mock(BackgroundTaskRunnerService.class));
                            bind(NotificationTaskModule.class).toInstance(mock(NotificationTaskModule.class));
                            bind(NotificationMqttTaskModule.class).toInstance(mock(NotificationMqttTaskModule.class));
                            bind(PushSenderMqtt.class).toInstance(mock(PushSenderMqtt.class));
                            bind(PluginPlatformTaskModule.class).toInstance(mock(PluginPlatformTaskModule.class));
                            bind(EventListenerModule.class).toInstance(mock(EventListenerModule.class));
                            bind(StartupTaskModule.class).toInstance(mock(StartupTaskModule.class));
                        }
                    });
            var field = Initializer.class.getDeclaredField("injector");
            field.setAccessible(true);
            field.set(initializer, injector);
            return injector;
        }).when(initializer).getInjector();
        try (var alerts = mockStatic(AlertWebsocketEndpoint.class);
             var plugins = mockStatic(PluginJarList.class);
             var logging = mockStatic(LoggerFactory.class, CALLS_REAL_METHODS)) {
            logging.when(LoggerFactory::getILoggerFactory).thenReturn(new org.slf4j.helpers.NOPLoggerFactory());
            var event = new ServletContextEvent(context);
            if (!origins.equals("https://admin.example.com")) {
                var failure = assertThrows(com.google.inject.CreationException.class,
                        () -> initializer.contextInitialized(event));
                assertTrue(failure.getMessage().contains("cors.allowed.origins"));
                assertTrue(!Files.exists(signal) || !Files.readString(signal).equals("OK"));
                alerts.verify(AlertWebsocketEndpoint::start, never());
            } else {
                initializer.contextInitialized(event);
                assertEquals("OK", Files.readString(signal));
                initializer.contextDestroyed(event);
            }
        }
    }

    @Test
    void failedTaskStartupUnwindsRetainedModulesWritesErrorSignalAndRethrows(@TempDir Path directory) throws Exception {
        var runner = mock(BackgroundTaskRunnerService.class);
        var notifications = mock(NotificationTaskModule.class);
        var mqtt = mock(NotificationMqttTaskModule.class);
        var failure = new IllegalStateException("MQTT startup failed");
        doThrow(failure).when(mqtt).init();
        var injector = Guice.createInjector(new ServletModule() {
            @Override protected void configureServlets() {
                bind(BackgroundTaskRunnerService.class).toInstance(runner);
                bind(NotificationTaskModule.class).toInstance(notifications);
                bind(NotificationMqttTaskModule.class).toInstance(mqtt);
            }
        });
        var initializer = spy(new Initializer());
        // Supply the same injector to GuiceServletContextListener and initTasks without starting the database.
        doReturn(injector).when(initializer).getInjector();
        var field = Initializer.class.getDeclaredField("injector");
        field.setAccessible(true);
        field.set(initializer, injector);
        Path signalFile = directory.resolve("install.flag");
        var context = mock(ServletContext.class);
        when(context.getInitParameter("initialization.completion.signal.file")).thenReturn(signalFile.toString());
        var event = new ServletContextEvent(context);
        try (var alerts = mockStatic(AlertWebsocketEndpoint.class);
             var logging = mockStatic(LoggerFactory.class, CALLS_REAL_METHODS)) {
            logging.when(LoggerFactory::getILoggerFactory).thenReturn(new org.slf4j.helpers.NOPLoggerFactory());
            assertSame(failure, assertThrows(IllegalStateException.class, () -> initializer.contextInitialized(event)));
            assertTrue(Files.exists(signalFile));
            String signal = Files.readString(signalFile);
            assertNotEquals("OK", signal);
            assertTrue(signal.contains("MQTT startup failed"), signal);
            var order = inOrder(notifications, mqtt, runner);
            order.verify(notifications).init();
            order.verify(mqtt).init();
            order.verify(mqtt).shutdown();
            order.verify(notifications).shutdown();
            order.verify(runner).shutdown();
            alerts.verify(AlertWebsocketEndpoint::stop);
            initializer.contextDestroyed(event);
            verifyNoMoreInteractions(notifications, mqtt, runner);
        }
    }

    @Test
    void pluginInitializerShutsDownBackgroundTaskRunnerOnDestroy() {
        var runner = mock(BackgroundTaskRunnerService.class);
        var context = mock(ServletContext.class);
        when(context.getContext("/")).thenReturn(context);
        var pluginInitializer = new AbstractPluginInitializer() {
            @Override protected String getPluginName() { return "TEST"; }
            @Override protected List<Module> getModules(ServletContext ctx, ServletContext coreCtx) {
                return List.of(new ServletModule() {
                    @Override protected void configureServlets() {
                        bind(BackgroundTaskRunnerService.class).toInstance(runner);
                    }
                });
            }
            @Override protected void initTasks(Injector injector) {
                injector.getInstance(BackgroundTaskRunnerService.class);
            }
        };
        var event = new ServletContextEvent(context);
        pluginInitializer.contextInitialized(event);
        verify(runner, never()).shutdown();
        pluginInitializer.contextDestroyed(event);
        pluginInitializer.contextDestroyed(event);
        verify(runner, times(1)).shutdown();
    }

    @Test
    void loadsLogbackFromPlainPathAndFileUri(@TempDir Path directory) throws Exception {
        Path config = Files.writeString(directory.resolve("custom logging.xml"),
                "<configuration><logger name='test.round3' level='TRACE'/></configuration>");
        var configure = Initializer.class.getDeclaredMethod("configureLogging", String.class);
        configure.setAccessible(true);
        for (String location : List.of(config.toString(), config.toUri().toString())) {
            var logs = new LoggerContext();
            try (var logging = mockStatic(LoggerFactory.class, CALLS_REAL_METHODS)) {
                logging.when(LoggerFactory::getILoggerFactory).thenReturn(logs);
                configure.invoke(null, location);
                assertEquals(Level.TRACE, logs.getLogger("test.round3").getLevel(), location);
            } finally {
                logs.stop();
            }
        }
    }
}
