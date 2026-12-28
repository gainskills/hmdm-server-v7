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

package com.hmdm.util;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.io.BaseEncoding;
import com.hmdm.rest.json.Response;
import com.hmdm.rest.json.SyncResponseInt;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.regex.Pattern;

public class CryptoUtil {
    private static final Logger logger = LoggerFactory.getLogger(CryptoUtil.class);
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final Pattern WHITESPACE = Pattern.compile("\\s");

    private static final char[] hexArray = "0123456789abcdef".toCharArray();

    private static final SecureRandom random = new SecureRandom();

    public CryptoUtil() {
    }

    public static String getMD5String(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            md.update(value.getBytes(StandardCharsets.UTF_8));
            byte[] digest = md.digest();
            return getHexString(digest);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    public static String getHexString(byte[] digest) {
        char[] hexChars = new char[digest.length * 2];

        for(int i = 0; i < digest.length; ++i) {
            int v = digest[i] & 255;
            hexChars[i * 2] = hexArray[v >>> 4];
            hexChars[i * 2 + 1] = hexArray[v & 15];
        }

        return (new String(hexChars)).toUpperCase();
    }

    /**
     * <p>Encodes the specified content into Base-64 URL-safe format according to RFC 3548.</p>
     *
     * @param digest a content to encode.
     * @return a base-64 encoded string representing the specified content.
     */
    public static String getBase64String(byte[] digest) {
        String hashString = BaseEncoding.base64Url().encode(digest);
        return hashString;
    }

    public static String calculateChecksum(InputStream fileContent) throws NoSuchAlgorithmException, IOException {
        // Calculate checksum
        MessageDigest md = MessageDigest.getInstance("MD5");
        try (InputStream is = new BufferedInputStream(fileContent);
             DigestInputStream dis = new DigestInputStream(is, md)) {
            byte[] buffer = new byte[65536];
            while (dis.read(buffer) != -1) {
                // digest will consume the content when read() called
            }
        }

        // to calculate message digest of the input string
        // returned as array of byte
        byte[] digest = md.digest();

        // Convert byte array into signum representation
        BigInteger no = new BigInteger(1, digest);

        // Convert message digest into hex value
        String hashtext = no.toString(16);

        // Add preceding 0s to make it 32 bit
        while (hashtext.length() < 32) {
            hashtext = "0" + hashtext;
        }

        return hashtext;
    }

    public static String getSHA1String(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            md.update( value.getBytes());
            byte[] digest = md.digest();

            char[] hexChars = new char[digest.length * 2];
            for (int i = 0; i < digest.length; i++) {
                int v = digest[i] & 0xFF;
                hexChars[i * 2] = hexArray[v >>> 4];
                hexChars[i * 2 + 1] = hexArray[v & 0x0F];
            }
            return new String(hexChars).toUpperCase();
        } catch (Exception e) {
            throw new RuntimeException( e );
        }
    }

    public static String getDataSignature(String hashSecret, Object data) {
        String s = "";
        try {
            s = OBJECT_MAPPER.writeValueAsString(data);
        } catch (Exception e) {
            logger.warn("Failed to serialize data for signature", e);
        }
        s = WHITESPACE.matcher(s).replaceAll("");
        String signature = CryptoUtil.getSHA1String(hashSecret + s);
        return signature;
    }

    public static boolean checkRequestSignature(String signature, String value) {
        if (signature == null || value == null) {
            return false;
        }
        try {
            String goodSignature = CryptoUtil.getSHA1String(value);
            return MessageDigest.isEqual(
                    signature.toUpperCase(java.util.Locale.ROOT).getBytes(java.nio.charset.StandardCharsets.UTF_8),
                    goodSignature.toUpperCase(java.util.Locale.ROOT).getBytes(java.nio.charset.StandardCharsets.UTF_8)
            );
        } catch (Exception e) {
            return false;
        }
    }

    public static String randomHexString(int length) {
        StringBuilder sb = new StringBuilder();

        for (int i = 0; i < length; i++) {
            sb.append(hexArray[random.nextInt(16)]);
        }

        return sb.toString();
    }


    public static String randomString(int length) {
        StringBuilder sb = new StringBuilder();

        for (int i = 0; i < length; i++) {
            int r = random.nextInt(62);
            if (r < 26) {
                sb.append((char)('a' + r));
            } else if (r < 52) {
                sb.append((char)('A' + (r - 26)));
            } else {
                sb.append((char)('0' + (r - 52)));
            }
        }

        return sb.toString();
    }
}
