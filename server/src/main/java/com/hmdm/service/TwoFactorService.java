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

package com.hmdm.service;

import com.google.common.io.BaseEncoding;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import jakarta.inject.Singleton;
import net.glxn.qrgen.core.image.ImageType;
import net.glxn.qrgen.javase.QRCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * RFC 6238 TOTP generator/verifier with optional AES-256-GCM encryption at rest.
 */
@Singleton
public class TwoFactorService {

    private static final Logger log = LoggerFactory.getLogger(TwoFactorService.class);

    static final String ENCRYPTED_PREFIX = "enc:v1:";
    private static final String DEFAULT_ISSUER = "Headwind MDM";
    private static final int SECRET_BYTES = 20; // 160-bit secret per RFC 4226/6238
    private static final int TIME_STEP_SECONDS = 30;
    private static final int ALLOWED_DRIFT_STEPS = 1;
    private static final int TOTP_DIGITS = 6;
    private static final int TOTP_MODULO = 1_000_000;
    private static final int GCM_IV_BYTES = 12;
    private static final int GCM_TAG_BITS = 128;
    private static final int QR_SIZE = 250;

    private static final BaseEncoding BASE32 = BaseEncoding.base32().omitPadding();
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final SecretKeySpec aesKey;
    private final String issuer;
    private final AtomicBoolean plaintextWarnLogged = new AtomicBoolean(false);

    @Inject
    public TwoFactorService(
            @Named("twofactor.encryption.key") String encryptionKey,
            @Named("rebranding.name") String rebrandingName) {
        this.aesKey = deriveAesKey(encryptionKey);
        this.issuer = (rebrandingName != null && !rebrandingName.isBlank())
                ? rebrandingName.trim()
                : DEFAULT_ISSUER;
    }

    private static SecretKeySpec deriveAesKey(String encryptionKey) {
        if (encryptionKey == null || encryptionKey.isBlank()) {
            return null;
        }
        try {
            byte[] keyBytes = MessageDigest.getInstance("SHA-256")
                    .digest(encryptionKey.getBytes(StandardCharsets.UTF_8));
            return new SecretKeySpec(keyBytes, "AES");
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Failed to initialize TOTP encryption key", e);
        }
    }

    public String generateSecret() {
        byte[] bytes = new byte[SECRET_BYTES];
        SECURE_RANDOM.nextBytes(bytes);
        return BASE32.encode(bytes);
    }

    public String protectSecret(String rawBase32Secret) {
        if (rawBase32Secret == null || rawBase32Secret.isBlank()) {
            throw new IllegalArgumentException("TOTP secret must not be empty");
        }
        if (aesKey == null) {
            if (plaintextWarnLogged.compareAndSet(false, true)) {
                log.warn("twofactor.encryption.key is not configured; TOTP secrets are stored unencrypted in PostgreSQL");
            }
            return rawBase32Secret;
        }
        try {
            byte[] iv = new byte[GCM_IV_BYTES];
            SECURE_RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, aesKey, new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] ciphertext = cipher.doFinal(rawBase32Secret.getBytes(StandardCharsets.UTF_8));
            byte[] combined = new byte[iv.length + ciphertext.length];
            System.arraycopy(iv, 0, combined, 0, iv.length);
            System.arraycopy(ciphertext, 0, combined, iv.length, ciphertext.length);
            return ENCRYPTED_PREFIX + Base64.getEncoder().encodeToString(combined);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Failed to encrypt TOTP secret", e);
        }
    }

    public String unprotectSecret(String storedSecret) {
        if (storedSecret == null || storedSecret.isBlank()) {
            return null;
        }
        if (!storedSecret.startsWith(ENCRYPTED_PREFIX)) {
            return storedSecret;
        }
        if (aesKey == null) {
            throw new IllegalStateException("Encrypted TOTP secret cannot be decrypted without twofactor.encryption.key");
        }
        try {
            byte[] combined = Base64.getDecoder().decode(storedSecret.substring(ENCRYPTED_PREFIX.length()));
            if (combined.length <= GCM_IV_BYTES) {
                throw new IllegalStateException("Malformed encrypted TOTP secret");
            }
            byte[] iv = new byte[GCM_IV_BYTES];
            byte[] ciphertext = new byte[combined.length - GCM_IV_BYTES];
            System.arraycopy(combined, 0, iv, 0, GCM_IV_BYTES);
            System.arraycopy(combined, GCM_IV_BYTES, ciphertext, 0, ciphertext.length);

            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, aesKey, new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] plaintext = cipher.doFinal(ciphertext);
            return new String(plaintext, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException("Failed to decrypt TOTP secret", e);
        }
    }

    public String buildOtpAuthUri(String accountName, String rawBase32Secret) {
        String safeAccount = (accountName == null || accountName.isBlank()) ? "user" : accountName.trim();
        String encodedIssuer = urlEncodePathSegment(issuer);
        String encodedAccount = urlEncodePathSegment(safeAccount);
        String encodedIssuerParam = URLEncoder.encode(issuer, StandardCharsets.UTF_8);
        return "otpauth://totp/" + encodedIssuer + ":" + encodedAccount
                + "?secret=" + rawBase32Secret
                + "&issuer=" + encodedIssuerParam
                + "&algorithm=SHA1&digits=" + TOTP_DIGITS + "&period=" + TIME_STEP_SECONDS;
    }

    public byte[] generateQrPng(String otpAuthUri) {
        return QRCode.from(otpAuthUri)
                .to(ImageType.PNG)
                .withSize(QR_SIZE, QR_SIZE)
                .stream()
                .toByteArray();
    }

    public boolean verifyCode(String storedSecret, String code) {
        return verifyCodeAtTime(storedSecret, code, System.currentTimeMillis() / 1000L);
    }

    boolean verifyCodeAtTime(String storedSecret, String code, long epochSeconds) {
        if (storedSecret == null || storedSecret.isBlank() || !isSixDigits(code)) {
            return false;
        }
        try {
            String rawSecret = unprotectSecret(storedSecret);
            if (rawSecret == null || rawSecret.isBlank()) {
                return false;
            }
            byte[] keyBytes = BASE32.decode(rawSecret.trim().toUpperCase(Locale.ROOT));
            long currentStep = Math.floorDiv(epochSeconds, TIME_STEP_SECONDS);
            byte[] providedBytes = code.getBytes(StandardCharsets.US_ASCII);

            boolean matched = false;
            for (int offset = -ALLOWED_DRIFT_STEPS; offset <= ALLOWED_DRIFT_STEPS; offset++) {
                String expected = generateTotp(keyBytes, currentStep + offset);
                if (MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII), providedBytes)) {
                    matched = true;
                }
            }
            return matched;
        } catch (Exception e) {
            log.warn("TOTP verification failed due to secret or crypto error: {}", e.getClass().getSimpleName());
            return false;
        }
    }

    String generateCodeAtTime(String rawBase32Secret, long epochSeconds) {
        byte[] keyBytes = BASE32.decode(rawBase32Secret.trim().toUpperCase(Locale.ROOT));
        long step = Math.floorDiv(epochSeconds, TIME_STEP_SECONDS);
        return generateTotp(keyBytes, step);
    }

    private static String generateTotp(byte[] keyBytes, long timeStep) {
        try {
            byte[] counter = ByteBuffer.allocate(8).putLong(timeStep).array();
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(keyBytes, "HmacSHA1"));
            byte[] hash = mac.doFinal(counter);
            int offset = hash[hash.length - 1] & 0x0F;
            int binary = ((hash[offset] & 0x7F) << 24)
                    | ((hash[offset + 1] & 0xFF) << 16)
                    | ((hash[offset + 2] & 0xFF) << 8)
                    | (hash[offset + 3] & 0xFF);
            int otp = binary % TOTP_MODULO;
            return String.format(Locale.ROOT, "%06d", otp);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Failed to compute TOTP", e);
        }
    }

    private static boolean isSixDigits(String code) {
        if (code == null || code.length() != TOTP_DIGITS) {
            return false;
        }
        for (int i = 0; i < TOTP_DIGITS; i++) {
            char c = code.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    private static String urlEncodePathSegment(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
