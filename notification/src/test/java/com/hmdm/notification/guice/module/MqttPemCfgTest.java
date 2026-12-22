/*
 * Headwind MDM: Open Source Android MDM Software https://h-mdm.com
 *
 * Copyright (C) 2019 Headwind Solutions LLC (https://h-mdm.com)
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except in compliance with the License. You may obtain a
 * copy of the License at http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License is distributed on an "AS IS" BASIS, WITHOUT
 * WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the License for the specific language governing permissions and limitations
 * under the License.
 */

package com.hmdm.notification.guice.module;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.google.inject.Guice;
import com.google.inject.Key;
import com.google.inject.name.Names;
import jakarta.servlet.ServletContext;
import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import org.apache.activemq.artemis.core.security.CheckType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Unit tests for the Artemis PEMCFG file generation ({@link NotificationMqttTaskModule#writePemCfg(String, String, String)}) — the on-disk artifact
 * that points the broker at the certbot PEM files. Verifies the generated contents and the fail-closed behaviour; whether Artemis actually honours
 * sslAutoReload is library behaviour covered by manual verification, not by this unit test.
 */
public class MqttPemCfgTest {

    @Test
    void writesSourceKeyAndCertLines(@TempDir Path dir) throws IOException {
        Path pemCfg = dir.resolve("hmdm-mqtt-broker.pemcfg");

        NotificationMqttTaskModule.writePemCfg(
                pemCfg.toString(), "/etc/hmdm/tls/current/privkey.pem", "/etc/hmdm/tls/current/fullchain.pem");

        assertEquals(
                "source.key=/etc/hmdm/tls/current/privkey.pem\n"
                        + "source.cert=/etc/hmdm/tls/current/fullchain.pem\n",
                Files.readString(pemCfg));
    }

    @Test
    void overwritesExistingFile(@TempDir Path dir) throws IOException {
        Path pemCfg = dir.resolve("broker.pemcfg");
        Files.writeString(pemCfg, "source.key=/old/key.pem\nsource.cert=/old/cert.pem\n");

        Path key = Files.createFile(dir.resolve("key.pem"));
        Path cert = Files.createFile(dir.resolve("cert.pem"));
        NotificationMqttTaskModule.writePemCfg(pemCfg.toString(), key.toString(), cert.toString());

        assertEquals("source.key=" + key + "\nsource.cert=" + cert + "\n", Files.readString(pemCfg));
    }

    @Test
    void createsMissingParentDirectories(@TempDir Path dir) throws IOException {
        Path pemCfg = dir.resolve("nested/sub/broker.pemcfg");

        NotificationMqttTaskModule.writePemCfg(pemCfg.toString(), "/k.pem", "/c.pem");

        assertTrue(Files.exists(pemCfg));
        assertEquals("source.key=/k.pem\nsource.cert=/c.pem\n", Files.readString(pemCfg));
    }

    @Test
    void unwritableTarget_failsClosedWithIllegalState(@TempDir Path dir) throws IOException {
        // The parent path is a regular file, so the directory chain cannot be created. writePemCfg must
        // fail closed (IllegalStateException) so startup aborts rather than serving stale / no TLS.
        Path file = dir.resolve("not-a-dir");
        Files.writeString(file, "x");
        Path pemCfg = file.resolve("broker.pemcfg");

        assertThrows(
                IllegalStateException.class,
                () -> NotificationMqttTaskModule.writePemCfg(pemCfg.toString(), "/k.pem", "/c.pem"));
    }

    @Test
    void escapesBackslashesAndLeadingSpacesForPropertiesParser(@TempDir Path dir) throws IOException {
        Path pemCfg = dir.resolve("escaped.pemcfg");
        String keyPath = " C:\\certs\\privkey.pem";
        String certPath = "C:\\certs\\fullchain.pem";

        NotificationMqttTaskModule.writePemCfg(pemCfg.toString(), keyPath, certPath);

        Properties parsed = new Properties();
        parsed.load(new StringReader(Files.readString(pemCfg)));
        assertEquals(keyPath, parsed.getProperty("source.key"));
        assertEquals(certPath, parsed.getProperty("source.cert"));
    }

    @Test
    void rejectsNewlinesInPemPathsAndLeavesNoTempFiles(@TempDir Path dir) throws IOException {
        Path pemCfg = dir.resolve("rejected.pemcfg");

        assertThrows(
                IllegalStateException.class,
                () -> NotificationMqttTaskModule.writePemCfg(pemCfg.toString(), "/k\n.pem", "/c.pem"));
        assertEquals(0, Files.list(dir).count());
    }

    @Test
    void deviceMqttUserAclIsRestrictedToSubscribeAndConsume() {
        assertTrue(NotificationMqttTaskModule.MQTT_USER_PERMISSIONS.contains(CheckType.CONSUME));
        assertFalse(NotificationMqttTaskModule.MQTT_USER_PERMISSIONS.contains(CheckType.SEND));
        assertFalse(NotificationMqttTaskModule.MQTT_USER_PERMISSIONS.contains(CheckType.MANAGE));
        assertFalse(NotificationMqttTaskModule.MQTT_USER_PERMISSIONS.contains(CheckType.EDIT));
        assertFalse(NotificationMqttTaskModule.MQTT_USER_PERMISSIONS.contains(CheckType.VIEW));
        assertFalse(NotificationMqttTaskModule.MQTT_USER_PERMISSIONS.contains(CheckType.BROWSE));
        assertFalse(NotificationMqttTaskModule.MQTT_USER_PERMISSIONS.contains(CheckType.DELETE_ADDRESS));
    }

    @Test
    void configModuleTrimsSettingsAndPreservesPasswordsStartingWithDollarBrace() {
        ServletContext context = mock(ServletContext.class);
        when(context.getInitParameter("mqtt.server.uri")).thenReturn("  ssl://mqtt.example.com:8883  ");
        when(context.getInitParameter("mqtt.external")).thenReturn(" true ");
        when(context.getInitParameter("mqtt.auth")).thenReturn(" 1 ");
        when(context.getInitParameter("mqtt.ca.path")).thenReturn("${mqtt.ca.path}");
        when(context.getInitParameter("mqtt.admin.password")).thenReturn("${not-a-placeholder");

        var injector = Guice.createInjector(new NotificationMqttConfigModule(context));
        assertEquals("ssl://mqtt.example.com:8883", injector.getInstance(Key.get(String.class, Names.named("mqtt.server.uri"))));
        assertEquals("true", injector.getInstance(Key.get(String.class, Names.named("mqtt.external"))));
        assertTrue(injector.getInstance(Key.get(Boolean.class, Names.named("mqtt.auth"))));
        assertEquals("", injector.getInstance(Key.get(String.class, Names.named("mqtt.ca.path"))));
        assertEquals("${not-a-placeholder", injector.getInstance(Key.get(String.class, Names.named("mqtt.admin.password"))));
    }

    @Test
    void onlyExactAdminPasswordPlaceholderUsesFallback() {
        ServletContext context = mock(ServletContext.class);
        var key = Key.get(String.class, Names.named("mqtt.admin.password"));
        when(context.getInitParameter("mqtt.admin.password")).thenReturn("${MySecret!}");
        assertEquals("${MySecret!}", Guice.createInjector(new NotificationMqttConfigModule(context)).getInstance(key));
        when(context.getInitParameter("mqtt.admin.password")).thenReturn("${mqtt.admin.password}");
        var first = Guice.createInjector(new NotificationMqttConfigModule(context));
        String generated = first.getInstance(key);
        assertTrue(generated.matches("[0-9a-f]{48}"));
        assertEquals(generated, first.getInstance(key));
        assertFalse(generated.equals(Guice.createInjector(new NotificationMqttConfigModule(context)).getInstance(key)));
    }

    @Test
    void invalidExternalModeCannotStartEmbeddedBroker() {
        ServletContext context = mock(ServletContext.class);
        when(context.getInitParameter("mqtt.external")).thenReturn("yes");
        var error = assertThrows(com.google.inject.CreationException.class,
                () -> Guice.createInjector(new NotificationMqttConfigModule(context)));
        assertTrue(error.getMessage().contains("mqtt.external"));
    }

    @Test
    void authenticatedExternalPublisherRequiresPassword() {
        ServletContext context = mock(ServletContext.class);
        when(context.getInitParameter("mqtt.external")).thenReturn(" TRUE ");
        when(context.getInitParameter("mqtt.auth")).thenReturn("1");
        when(context.getInitParameter("mqtt.server.uri")).thenReturn("host:1883");
        for (String password : new String[]{null, "   ", "${mqtt.admin.password}"}) {
            when(context.getInitParameter("mqtt.admin.password")).thenReturn(password);
            var error = assertThrows(com.google.inject.CreationException.class,
                    () -> Guice.createInjector(new NotificationMqttConfigModule(context)));
            assertTrue(error.getMessage().contains("mqtt.admin.password"));
        }
    }

    @Test
    void configCannotReplaceKeyOrCertificate(@TempDir Path dir) throws IOException {
        Path key = Files.writeString(dir.resolve("key"), "private");
        Path cert = Files.writeString(dir.resolve("cert"), "public");
        Path alias = Files.createLink(dir.resolve("alias"), key);
        for (Path target : new Path[]{key, cert, alias}) {
            assertThrows(IllegalStateException.class, () -> NotificationMqttTaskModule.writePemCfg(
                    target.toString(), key.toString(), cert.toString()));
            assertEquals("private", Files.readString(key));
            assertEquals("public", Files.readString(cert));
            assertEquals("private", Files.readString(alias));
        }
    }
}
