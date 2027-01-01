package com.hmdm.util;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

import static org.junit.Assert.*;

public class ChecksumTest {
    @Test
    public void preservesKnownDigests() throws Exception {
        assertEquals("d41d8cd98f00b204e9800998ecf8427e", CryptoUtil.calculateChecksum(new ByteArrayInputStream(new byte[0])));
        assertEquals("900150983cd24fb0d6963f7d28e17f72", CryptoUtil.calculateChecksum(
                new ByteArrayInputStream("abc".getBytes(StandardCharsets.UTF_8))));
    }

    @Test
    public void consumesShortReadsAcrossSeveralBuffersAndClosesInput() throws Exception {
        byte[] payload = new byte[200_003];
        for (int i = 0; i < payload.length; i++) payload[i] = (byte) (i * 31);
        boolean[] closed = {false};
        var input = new ByteArrayInputStream(payload) {
            @Override
            public synchronized int read(byte[] bytes, int offset, int length) {
                return super.read(bytes, offset, Math.min(length, 13));
            }

            @Override
            public void close() {
                closed[0] = true;
            }
        };
        assertEquals(HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(payload)),
                CryptoUtil.calculateChecksum(input));
        assertTrue(closed[0]);
    }

    @Test
    public void propagatesReadFailureAndClosesInput() {
        boolean[] closed = {false};
        IOException failure = new IOException("fixture read failure");
        var input = new InputStream() {
            @Override
            public int read() throws IOException {
                throw failure;
            }

            @Override
            public void close() {
                closed[0] = true;
            }
        };
        assertSame(failure, assertThrows(IOException.class, () -> CryptoUtil.calculateChecksum(input)));
        assertTrue(closed[0]);
    }
}
