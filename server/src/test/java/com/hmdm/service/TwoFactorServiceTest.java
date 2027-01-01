package com.hmdm.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TwoFactorServiceTest {

    // RFC 6238 Appendix B test secret ("12345678901234567890" in Base32)
    private static final String RFC_TEST_SECRET = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";

    @Test
    void verifiesRfc6238VectorsAndDriftWindow() {
        TwoFactorService service = new TwoFactorService("", "Test MDM");

        // RFC 6238 SHA1 test vector at T=59 -> 94287082 -> 6-digit "287082"
        assertTrue(service.verifyCodeAtTime(RFC_TEST_SECRET, "287082", 59L));
        // Previous step (step 1) still accepted at T=60 (step 2) within +-1 drift
        assertTrue(service.verifyCodeAtTime(RFC_TEST_SECRET, "287082", 60L));
        // Outside +-1 step drift (step 3, T=90) rejected
        assertFalse(service.verifyCodeAtTime(RFC_TEST_SECRET, "287082", 90L));
        // Malformed codes rejected
        assertFalse(service.verifyCodeAtTime(RFC_TEST_SECRET, "28708", 59L));
        assertFalse(service.verifyCodeAtTime(RFC_TEST_SECRET, "abcdef", 59L));
        assertFalse(service.verifyCodeAtTime(RFC_TEST_SECRET, null, 59L));
    }

    @Test
    void encryptsAndDecryptsAtRestWithAesGcm() {
        TwoFactorService encrypted = new TwoFactorService("strong-server-secret-key", "Custom Brand");
        String rawSecret = encrypted.generateSecret();

        String stored = encrypted.protectSecret(rawSecret);
        assertTrue(stored.startsWith(TwoFactorService.ENCRYPTED_PREFIX));
        assertNotEquals(rawSecret, stored);
        assertEquals(rawSecret, encrypted.unprotectSecret(stored));

        long now = 1_700_000_000L;
        String code = encrypted.generateCodeAtTime(rawSecret, now);
        assertTrue(encrypted.verifyCodeAtTime(stored, code, now));
        // Backward compatibility: plaintext secret still verifiable when encryption key is enabled
        assertTrue(encrypted.verifyCodeAtTime(rawSecret, code, now));

        // Wrong key fails closed
        TwoFactorService wrongKey = new TwoFactorService("different-key", "");
        assertFalse(wrongKey.verifyCodeAtTime(stored, code, now));

        // Missing key fails closed on encrypted secret
        TwoFactorService noKey = new TwoFactorService("", "");
        assertFalse(noKey.verifyCodeAtTime(stored, code, now));
    }

    @Test
    void buildsOtpAuthUriAndQrPng() {
        TwoFactorService service = new TwoFactorService("", "My MDM");
        String uri = service.buildOtpAuthUri("admin", RFC_TEST_SECRET);
        assertTrue(uri.startsWith("otpauth://totp/My%20MDM:admin?secret=" + RFC_TEST_SECRET));
        assertTrue(uri.contains("issuer=My+MDM"));

        byte[] png = service.generateQrPng(uri);
        assertNotNull(png);
        assertTrue(png.length > 100);
        // PNG magic bytes: 89 50 4E 47
        assertEquals((byte) 0x89, png[0]);
        assertEquals((byte) 0x50, png[1]);
        assertEquals((byte) 0x4E, png[2]);
        assertEquals((byte) 0x47, png[3]);
    }
}
