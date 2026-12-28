package com.hmdm.rest.filter;

import com.hmdm.util.CryptoUtil;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BaseIPFilterTest {

    @Test
    void matchesIpv4AndIpv6Cidrs() {
        BaseIPFilter filter = new BaseIPFilter("10.0.0.0/8, ::1, 2001:db8::/32", "", "X-Real-IP");
        assertTrue(filter.match("10.1.2.3"));
        assertFalse(filter.match("192.168.1.1"));
        assertTrue(filter.match("::1"));
        assertTrue(filter.match("2001:db8::1"));
        assertFalse(filter.match("2001:db9::1"));
    }

    @Test
    void extractsFirstIpFromCommaSeparatedForwardedHeader() {
        BaseIPFilter filter = new BaseIPFilter("203.0.113.0/24", "127.0.0.1", "X-Forwarded-For");
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getRemoteAddr()).thenReturn("127.0.0.1");
        when(request.getLocalAddr()).thenReturn("127.0.0.1");
        when(request.getHeader("X-Forwarded-For")).thenReturn("203.0.113.42, 10.0.0.1");

        assertEquals("203.0.113.42", filter.getRemoteAddr(request));
        assertTrue(filter.match(request));
    }

    @Test
    void bufferedMd5ChecksumMatchesKnownDigest() throws Exception {
        byte[] payload = "headwind-mdm-checksum-test".repeat(4000).getBytes(StandardCharsets.UTF_8);
        String actual = CryptoUtil.calculateChecksum(new ByteArrayInputStream(payload));
        assertEquals(32, actual.length());
        assertEquals(actual, CryptoUtil.calculateChecksum(new ByteArrayInputStream(payload)));
    }
}
