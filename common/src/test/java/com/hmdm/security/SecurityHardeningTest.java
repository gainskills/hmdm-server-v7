package com.hmdm.security;

import com.hmdm.event.CustomerCreatedEvent;
import com.hmdm.event.EventListener;
import com.hmdm.event.EventService;
import com.hmdm.event.EventType;
import com.hmdm.persistence.domain.Customer;
import com.hmdm.persistence.domain.User;
import com.hmdm.service.EmailService;
import com.hmdm.util.BackgroundTaskRunnerService;
import com.hmdm.util.CryptoUtil;
import com.hmdm.util.FileUtil;
import com.hmdm.util.SerializationUtil;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InvalidClassException;
import java.io.Serializable;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class SecurityHardeningTest {
    @Test
    void streamedChecksumsMatchIndependentVectorsAcrossBufferBoundaries() throws Exception {
        for (var vector : java.util.Map.of(
                "", "d41d8cd98f00b204e9800998ecf8427e",
                "abc", "900150983cd24fb0d6963f7d28e17f72",
                "headwind-mdm-checksum-test".repeat(4000), "e154ad5e0e8c53dec319571ba5691ed0").entrySet()) {
            var input = new java.io.ByteArrayInputStream(vector.getKey().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            assertEquals(vector.getValue(), CryptoUtil.calculateChecksum(input));
        }
    }

    @Test
    void alertSearchDiagnosticsOmitMessageContent() {
        var filter = new com.hmdm.rest.json.AlertFilter();
        filter.setMessageFilter("private-content");
        assertFalse(filter.toString().contains("private-content"));
    }


    @Test
    void scopedUserDoesNotEscapeAndRestoresLegacyContext() {
        User user = new User();
        user.setCustomerId(20);
        SecurityContext.init(10);
        try {
            var previous = SecurityContext.get();
            assertSame(user, SecurityContext.callAs(user, () -> SecurityContext.get().getCurrentUser().orElseThrow()));
            assertSame(previous, SecurityContext.get());
            var failure = new java.io.IOException("request failed");
            assertSame(failure, assertThrows(java.io.IOException.class, () -> SecurityContext.callAs(user, () -> {
                assertEquals(20, SecurityContext.get().getCurrentCustomerId().orElseThrow());
                throw failure;
            })));
            assertSame(previous, SecurityContext.get());
        } finally {
            SecurityContext.release();
        }
        assertNull(SecurityContext.get());
    }

    @Test
    void checkRequestSignatureValidatesAndFailsClosed() {
        String value = "secret-value";
        String valid = CryptoUtil.getSHA1String(value);
        assertTrue(CryptoUtil.checkRequestSignature(valid, value));
        assertTrue(CryptoUtil.checkRequestSignature(valid.toLowerCase(), value));
        assertFalse(CryptoUtil.checkRequestSignature("wrong", value));
        assertFalse(CryptoUtil.checkRequestSignature(null, value));
        assertFalse(CryptoUtil.checkRequestSignature(valid, null));
    }

    @Test
    void serializationFilterAllowsDomainUserAndBlocksDisallowedTypes() throws Exception {
        User user = new User();
        user.setId(42);
        user.setLogin("alice");
        String encoded = SerializationUtil.serializeToString(user);
        User decoded = SerializationUtil.deserializeFromString(encoded, User.class);
        assertNotNull(decoded);
        assertEquals("alice", decoded.getLogin());

        String blockedEncoded = SerializationUtil.serializeToString(new DisallowedPayload("boom"));
        assertThrows(InvalidClassException.class,
                () -> SerializationUtil.deserializeFromString(blockedEncoded, Object.class));
    }

    @Test
    void saturatedExecutorRejectsUploadsButPreservesCapturedWrites() throws Exception {
        var runner = new BackgroundTaskRunnerService();
        var release = new CountDownLatch(1);
        var writes = new AtomicInteger();
        try {
            Runnable blocked = () -> {
                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            };
            for (int i = 0; i < 266; i++) runner.submitTask(blocked);
            assertThrows(java.util.concurrent.RejectedExecutionException.class, () -> runner.submitTask(blocked));
            runner.submitWrite(writes::incrementAndGet);
            assertEquals(1, writes.get());
            var events = new EventService(runner);
            var initialized = new CountDownLatch(1);
            var caller = Thread.currentThread();
            events.addEventListener(new EventListener<CustomerCreatedEvent>() {
                public EventType getSupportedEventType() { return EventType.CUSTOMER_CREATED; }
                public void onEvent(CustomerCreatedEvent event) {
                    if (Thread.currentThread() != caller) initialized.countDown();
                }
            });
            Customer customer = new Customer();
            customer.setId(7);
            events.fireEvent(new CustomerCreatedEvent(customer));
            release.countDown();
            assertTrue(initialized.await(3, TimeUnit.SECONDS), "Customer initialization lost during saturation");
        } finally {
            release.countDown();
            runner.shutdown();
        }
    }

    @Test
    void scheduledBackgroundTasksContinueAfterUncaughtRuntimeException() throws Exception {
        BackgroundTaskRunnerService runner = new BackgroundTaskRunnerService();
        try {
            AtomicInteger runs = new AtomicInteger();
            CountDownLatch secondRun = new CountDownLatch(1);
            runner.submitFixedDelayTask(() -> {
                if (runs.incrementAndGet() == 1) {
                    throw new RuntimeException("transient failure");
                }
                secondRun.countDown();
            }, 10, 20, TimeUnit.MILLISECONDS);
            assertTrue(secondRun.await(3, TimeUnit.SECONDS), "Scheduled task stopped after first exception");
        } finally {
            runner.shutdown();
        }
    }

    @Test
    void emailServiceBlocksPathTraversalLanguageAndFallsBackToEnglish(@TempDir Path tempDir) throws Exception {
        Path secret = tempDir.resolve("secret.txt");
        Files.writeString(secret, "TOP-SECRET-CONTENT");
        Path templates = tempDir.resolve("emails");
        Files.createDirectories(templates);
        Files.writeString(templates.resolve("signup_en.txt"), "Welcome to ${appName} at ${baseUrl}");

        String templatePattern = templates.resolve("signup__LANGUAGE_.txt").toString();
        EmailService service = new EmailService(
                "", 25, false, false, "", "", "", "", "",
                "HMDM", "https://mdm.example",
                templatePattern, templatePattern,
                templatePattern, templatePattern,
                templatePattern, templatePattern
        );

        String body = service.getVerifyEmailSubj("../secret");
        assertNotNull(body);
        assertFalse(body.contains("TOP-SECRET-CONTENT"));
        assertTrue(body.contains("Welcome to HMDM"));
    }

    @Test
    void localizedEmailDirectoriesUseEnglishFallbackWithinTemplateRoot(@TempDir Path root) throws Exception {
        Path templates = Files.createDirectory(root.resolve("emails"));
        Files.writeString(Files.createDirectory(templates.resolve("en")).resolve("subject"), "English");
        Files.writeString(Files.createDirectory(templates.resolve("ru")).resolve("subject"), "Русский");
        String pattern = templates.resolve("_LANGUAGE_/subject").toString();
        EmailService service = new EmailService("", 25, false, false, "", "", "", "", "",
                "HMDM", "https://mdm.example", pattern, pattern, pattern, pattern, pattern, pattern);
        assertEquals("Русский", service.getVerifyEmailSubj("ru"));
        assertEquals("English", service.getVerifyEmailSubj("de"));
        assertEquals("English", service.getVerifyEmailSubj("../ru"));
    }

    @Test
    void fileUtilMoveAndDeleteEnforceCustomerDirectoryContainment(@TempDir Path tempDir) throws Exception {
        Path filesRoot = tempDir.resolve("files");
        Path tenantA = filesRoot.resolve("tenantA");
        Path tenantB = filesRoot.resolve("tenantB");
        Files.createDirectories(tenantA);
        Files.createDirectories(tenantB);
        Path victim = tenantB.resolve("victim.txt");
        Files.writeString(victim, "keep-me");

        Customer customerA = new Customer();
        customerA.setFilesDir("tenantA");

        // Deleting outside tenantA or targeting tenantA's own root directory must fail
        assertFalse(FileUtil.deleteFile(customerA, filesRoot.toString(), "../tenantB/victim.txt"));
        assertFalse(FileUtil.deleteFile(customerA, filesRoot.toString(), ""));
        assertTrue(Files.exists(victim));
        assertTrue(Files.isDirectory(tenantA));

        // Moving into another tenant's directory via traversal must fail
        Path tmpUpload = tempDir.resolve("upload.tmp");
        Files.writeString(tmpUpload, "payload");
        assertNull(FileUtil.moveFile(customerA, filesRoot.toString(), "../tenantB", tmpUpload.toString(), "pwn.txt"));
        assertFalse(Files.exists(tenantB.resolve("pwn.txt")));

        // Valid move and delete inside tenantA succeed
        var moved = FileUtil.moveFile(customerA, filesRoot.toString(), "sub", tmpUpload.toString(), "ok.txt");
        assertNotNull(moved);
        assertTrue(Files.isRegularFile(tenantA.resolve("sub/ok.txt")));
        assertTrue(FileUtil.deleteFile(customerA, filesRoot.toString(), "sub/ok.txt"));
        assertFalse(Files.exists(tenantA.resolve("sub/ok.txt")));
    }

    private static class DisallowedPayload implements Serializable {
        private final String data;
        DisallowedPayload(String data) {
            this.data = data;
        }
    }
}
