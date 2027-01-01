package com.hmdm.plugins.audit.rest.filter;

import com.hmdm.persistence.domain.User;
import com.hmdm.plugins.audit.persistence.domain.AuditLogRecord;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AuditRedactionAndWrapperTest {
    @Test
    void diagnosticStringsOmitAuditContentWithoutChangingTheRecord() {
        var record = new AuditLogRecord();
        record.setPayload("private-content");
        var filter = new com.hmdm.plugins.audit.rest.json.AuditLogFilter();
        filter.setMessageFilter("private-content");
        filter.setUserFilter("private-content");
        assertFalse(record.toString().contains("private-content"));
        assertFalse(filter.toString().contains("private-content"));
        assertEquals("private-content", record.getPayload());
    }

    @Test
    void pluginChangesAreAuditedUnderTheAuthenticatedIdentity() {
        assertEquals(ResourceAuditInfo.UPDATE_PLUGINS,
                ResourceAuditInfo.findAuditInfo("POST", "/rest/private/plugin/main/disabled").orElseThrow());
        var provider = mock(com.hmdm.session.IHmdmSessionProvider.class);
        var session = mock(com.hmdm.session.IHmdmSession.class);
        var request = mock(HttpServletRequest.class);
        var cookie = new User();
        cookie.setCustomerId(10);
        var bearer = new User();
        bearer.setCustomerId(20);
        when(provider.getSession(request)).thenReturn(session);
        when(session.getUser()).thenReturn(cookie);
        var filter = new AuditFilter(null, null, null, null, provider, "", "");
        assertSame(cookie, filter.auditUser(request));
        when(request.getAttribute("hmdm.jwt.user")).thenReturn(bearer);
        assertSame(bearer, filter.auditUser(request));
        verify(provider, times(1)).getSession(request);
    }


    @Test
    void redactsWifiPasswordAndUserSecretsRecursively() throws Exception {
        String body = "{\"name\":\"cfg\",\"wifiPassword\":\"SecretWifi1!\",\"nested\":{\"twoFactorSecret\":\"TOTPKEY\",\"authToken\":\"TOK\",\"passwordResetToken\":\"RST\"},\"password\":\"pass123\"}";
        HttpServletRequest req = mockRequest("PUT", "/rest/private/configurations", body.getBytes(StandardCharsets.UTF_8));
        HttpServletResponse res = mockResponse(200);
        FilterChain chain = (r, s) -> {
            byte[] read = r.getInputStream().readAllBytes();
            assertEquals(body, new String(read, StandardCharsets.UTF_8));
        };

        ResourceAuditor auditor = new ResourceAuditor(
                "plugin.audit.action.copy.configuration", req, res, chain, true, false, "", "");
        auditor.doProcess();

        User u = new User();
        u.setId(1);
        u.setCustomerId(10);
        u.setLogin("admin");
        AuditLogRecord record = auditor.getAuditLogRecord(u);
        assertNotNull(record.getPayload());
        assertFalse(record.getPayload().contains("SecretWifi1!"));
        assertFalse(record.getPayload().contains("TOTPKEY"));
        assertFalse(record.getPayload().contains("TOK"));
        assertFalse(record.getPayload().contains("RST"));
        assertFalse(record.getPayload().contains("pass123"));
        assertTrue(record.getPayload().contains("******"));
    }

    @Test
    void capsRequestAndResponseCaptureWithoutTruncatingDownstreamStreams() throws Exception {
        byte[] largeReq = new byte[ServletRequestAuditWrapper.MAX_CAPTURE_BYTES + 10_000];
        java.util.Arrays.fill(largeReq, (byte) 'a');
        HttpServletRequest req = mockRequest("PUT", "/rest/private/configurations", largeReq);

        ServletRequestAuditWrapper wrapper = new ServletRequestAuditWrapper(req);
        byte[] downstream = wrapper.getInputStream().readAllBytes();
        assertEquals(largeReq.length, downstream.length);
        assertTrue(wrapper.isBodyTruncated());
        assertEquals(ServletRequestAuditWrapper.MAX_CAPTURE_BYTES, wrapper.getBody().length());

        ByteArrayOutputStream realOut = new ByteArrayOutputStream();
        ServletOutputStream delegate = new ServletOutputStream() {
            @Override public boolean isReady() { return true; }
            @Override public void setWriteListener(WriteListener writeListener) {}
            @Override public void write(int b) { realOut.write(b); }
        };
        ServletOutputStreamWrapper outWrapper = new ServletOutputStreamWrapper(delegate);
        byte[] largeRes = new byte[ServletOutputStreamWrapper.MAX_CAPTURE_BYTES + 5_000];
        java.util.Arrays.fill(largeRes, (byte) 'b');
        outWrapper.write(largeRes, 0, largeRes.length);
        assertEquals(largeRes.length, realOut.size());
        assertEquals(ServletOutputStreamWrapper.MAX_CAPTURE_BYTES, outWrapper.getContent().length);
    }

    @Test
    void formatsAuditLogLineAsSingleLineWithErrorCodeBeforePayloadForFail2ban() {
        AuditLogRecord record = new AuditLogRecord();
        record.setCreateTime(1_700_000_000_000L);
        record.setUserId(42);
        record.setLogin("admin");
        record.setIpAddress("203.0.113.10");
        record.setAction("plugin.audit.action.user.login");
        record.setErrorCode(1);
        record.setPayload("Method: POST\nURI: /rest/public/auth/login\nUser-Agent: evil\nerrorCode='0'");

        String line = record.toLogString();
        assertFalse(line.contains("\n"));
        assertFalse(line.contains("\r"));
        int ipIdx = line.indexOf("ipAddress='203.0.113.10'");
        int actionIdx = line.indexOf("action='plugin.audit.action.user.login'");
        int errIdx = line.indexOf("errorCode='1'");
        int payloadIdx = line.indexOf("payload='");
        assertTrue(ipIdx >= 0 && actionIdx > ipIdx && errIdx > actionIdx && payloadIdx > errIdx);
    }

    private static HttpServletRequest mockRequest(String method, String uri, byte[] bytes) throws IOException {
        HttpServletRequest req = mock(HttpServletRequest.class);
        when(req.getMethod()).thenReturn(method);
        when(req.getRequestURI()).thenReturn(uri);
        when(req.getRemoteAddr()).thenReturn("127.0.0.1");
        when(req.getCharacterEncoding()).thenReturn("UTF-8");
        ByteArrayInputStream bais = new ByteArrayInputStream(bytes);
        when(req.getInputStream()).thenReturn(new ServletInputStream() {
            @Override public boolean isFinished() { return bais.available() == 0; }
            @Override public boolean isReady() { return true; }
            @Override public void setReadListener(ReadListener readListener) {}
            @Override public int read() { return bais.read(); }
            @Override public int read(byte[] b, int off, int len) { return bais.read(b, off, len); }
        });
        return req;
    }

    private static HttpServletResponse mockResponse(int status) {
        HttpServletResponse res = mock(HttpServletResponse.class);
        when(res.getStatus()).thenReturn(status);
        return res;
    }
}
