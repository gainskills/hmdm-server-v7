package com.hmdm.rest.filter;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BaseIPFilterTest {

    @Test
    void cidrZeroMatchesAllIpv4Addresses() {
        BaseIPFilter filter = new BaseIPFilter("0.0.0.0/0", "", "X-Real-IP");
        assertTrue(filter.match("127.0.0.1"));
        assertTrue(filter.match("192.168.10.20"));
        assertTrue(filter.match("203.0.113.42"));
    }

    @Test
    void cidrWithHostBitsMatchesSubnetProperly() {
        BaseIPFilter filter = new BaseIPFilter("192.168.1.5/24, 10.20.30.40/32", "", "X-Real-IP");
        assertTrue(filter.match("192.168.1.1"));
        assertTrue(filter.match("192.168.1.254"));
        assertFalse(filter.match("192.168.2.1"));
        assertTrue(filter.match("10.20.30.40"));
        assertFalse(filter.match("10.20.30.41"));
    }

    @Test
    void invalidCidrPrefixIsRejectedSafely() {
        BaseIPFilter filter = new BaseIPFilter("10.0.0.0/33,10.0.0.0/-1", "", "X-Real-IP");
        assertFalse(filter.match("10.0.0.1"));
    }
}
