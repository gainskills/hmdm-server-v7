package com.hmdm.rest.filter;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.servlet.http.HttpServletRequest;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.LinkedList;
import java.util.List;

public class BaseIPFilter {

    private Logger logger = LoggerFactory.getLogger(BaseIPFilter.class);

    public class Net {
        private byte[] value;
        private byte[] mask;

        public Net(String net) throws Exception {
            String[] s = net.trim().split("/");
            if (s.length > 2) {
                throw new Exception("Wrong network description, should be at most one / sign");
            }
            value = InetAddress.getByName(s[0].trim()).getAddress();
            int maxBits = value.length * 8;
            int maskLength = s.length == 1 ? maxBits : Integer.parseInt(s[1].trim());
            if (maskLength < 0 || maskLength > maxBits) {
                throw new Exception("Invalid CIDR prefix length: " + maskLength);
            }
            mask = new byte[value.length];
            for (int i = 0; i < value.length; i++) {
                int bits = Math.min(8, Math.max(0, maskLength - i * 8));
                mask[i] = bits == 0 ? 0 : (byte) (0xFF << (8 - bits));
                value[i] = (byte) (value[i] & mask[i]);
            }
        }

        public boolean match(byte[] ip) {
            if (ip.length != mask.length) {
                return false;
            }
            for (int i = 0; i < ip.length; i++) {
                if ((ip[i] & mask[i]) != value[i]) {
                    return false;
                }
            }
            return true;
        }
    }

    /**
     * <p>Whitelist of allowed networks/addresses</p>
     */
    private List<Net> whitelist;

    /**
     * <p>Empty whitelist means all IPs are allowed</p>
     */
    private boolean allAllowed = false;

    /**
     * <p>IP addresses of reverse proxies</p>
     */
    private String[] proxies;

    /**
     * <p>Header containing real IP address when a proxy is used</p>
     */
    private String ipHeader;

    public BaseIPFilter(String allowedNets, String proxyIps, String ipHeader) {
        if (null == allowedNets || "".equals(allowedNets)) {
            allAllowed = true;
        } else {
            whitelist = new LinkedList<Net>();
            String[] nets = allowedNets.split(",");
            for (String net : nets) {
                try {
                    whitelist.add(new Net(net));
                } catch (Exception e) {
                    logger.error(e.getMessage());
                }
            }
        }
        this.ipHeader = !"".equals(ipHeader) ? ipHeader : "X-Real-IP";
        this.proxies = !"".equals(proxyIps) ? proxyIps.split(",") : new String[0];
    }

    public boolean match(HttpServletRequest request) {
        if (allAllowed) {
            return true;
        }
        return match(getRemoteAddr(request));
    }

    // For tests only, don't use this directly
    // because if a proxy is used, this will return false result
    public boolean match(String ipStr) {
        if (allAllowed) {
            return true;
        }
        InetAddress addr;
        try {
            addr = InetAddress.getByName(ipStr);
        } catch (UnknownHostException e) {
            // We shouldn't be here!
            logger.warn(e.getMessage());
            // Attempt to hack? Let's block it!
            return false;
        }
        byte[] ipBytes = addr.getAddress();
        for (Net net : whitelist) {
            if (net.match(ipBytes)) {
                return true;
            }
        }
        logger.info(ipStr + " doesn't match the whitelist, blocked");
        return false;
    }

    public String getRemoteAddr(HttpServletRequest request) {
        boolean isFromProxy = false;
        if (request.getRemoteAddr().equals(request.getLocalAddr())) {
            isFromProxy = true;
        } else {
            for (String p : proxies) {
                if (request.getRemoteAddr().equals(p.trim())) {
                    isFromProxy = true;
                    break;
                }
            }
        }
        if (isFromProxy) {
            String forwardedIp = request.getHeader(ipHeader);
            if (forwardedIp != null && !forwardedIp.isBlank()) {
                int comma = forwardedIp.indexOf(',');
                return (comma >= 0 ? forwardedIp.substring(0, comma) : forwardedIp).trim();
            }
        }
        return request.getRemoteAddr();
    }
}
