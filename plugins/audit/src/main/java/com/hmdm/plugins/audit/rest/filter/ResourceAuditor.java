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

package com.hmdm.plugins.audit.rest.filter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hmdm.persistence.domain.User;
import com.hmdm.plugins.audit.persistence.domain.AuditLogRecord;
import com.hmdm.rest.filter.BaseIPFilter;
import com.hmdm.rest.json.Response;
import org.json.JSONException;
import org.json.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

/**
 * <p>An auditor for a single request-response chain.</p>
 *
 * @author isv
 */
class ResourceAuditor {

    private static final Logger logger = LoggerFactory.getLogger(ResourceAuditor.class);
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    /**
     * <p>A key in message resource bundle referring to description of action mapped to audited request.</p>
     */
    private final String auditLogActionKey;

    /**
     * <p>An incoming request being processed.</p>
     */
    private final ServletRequest request;

    /**
     * <p>A response to be sent to client.</p>
     */
    private final ServletResponseAuditWrapper response;

    /**
     * <p>A filter chain</p>
     */
    private final FilterChain chain;

    /**
     * <p>A flag indicating if request data must be saved as a payload.</p>
     */
    private final boolean payload;

    /**
     * <p>A flag indicating if response is in Headwind MDM standard format and should be checked for errors.</p>
     */
    private final boolean checkResponse;

    private final BaseIPFilter remoteAddrResolver;

    /**
     * <p>Constructs new <code>ResourceAuditor</code> instance. This implementation does nothing.</p>
     */
    ResourceAuditor(String auditLogActionKey, ServletRequest request, ServletResponse response,
                    FilterChain chain, boolean payload, boolean checkResponse, String proxyIps, String ipHeader) throws IOException {
        this(auditLogActionKey, request, response, chain, payload, checkResponse, new BaseIPFilter("", proxyIps, ipHeader));
    }

    ResourceAuditor(String auditLogActionKey, ServletRequest request, ServletResponse response,
                    FilterChain chain, boolean payload, boolean checkResponse, BaseIPFilter remoteAddrResolver) throws IOException {
        this.auditLogActionKey = auditLogActionKey;
        if (payload) {
            // Wrap request only if we need to log it
            this.request = new ServletRequestAuditWrapper((HttpServletRequest)request);
        } else {
            this.request = request;
        }
        this.response = new ServletResponseAuditWrapper((HttpServletResponse)response);
        this.chain = chain;
        this.payload = payload;
        this.checkResponse = checkResponse;
        this.remoteAddrResolver = remoteAddrResolver;
    }

    /**
     * <p>Executes the request/response chain and captures data necessary for auditing.</p>
     *
     * @throws IOException if an unexpected I/O error occurs.
     * @throws ServletException if an unexpected error occurs.
     */
    void doProcess() throws IOException, ServletException {
        chain.doFilter(this.request, this.response);
    }

    /**
     * <p>Gets the audit log record for the target request/response chain.</p>
     *
     * @return an audit log record evaluated based on the request processing results or <code>null</code> if no such
     *         record is available.
     * @throws IOException if an unexpected I/O error occurs.
     */
    AuditLogRecord getAuditLogRecord(User currentUser) throws IOException {
        final HttpServletRequest httpRequest = (HttpServletRequest) this.request;
        String action = this.auditLogActionKey;
        String payloadString = null;
        String requestedLogin = null;
        if (payload) {
            ServletRequestAuditWrapper requestWrapper = (ServletRequestAuditWrapper)this.request;
            payloadString = "Method: " + requestWrapper.getMethod() + "\n" +
                    "URI: " + requestWrapper.getRequestURI();
            String body = requestWrapper.getBody();
            if (body != null && body.length() > 0) {
                if (needStripPassword(action)) {
                    if (requestWrapper.isBodyTruncated()) {
                        body = "[redacted truncated payload]";
                    } else {
                        // Since we parse JSON anyway, let's extract and log the login from the request
                        StripPasswordResponse response = stripPassword(body);
                        body = response.result;
                        requestedLogin = response.login;
                    }
                } else if (requestWrapper.isBodyTruncated()) {
                    body = body + "...[truncated]";
                }
                payloadString += "\nBody: " + body;
            }
            payloadString += "\nUser-Agent: " + httpRequest.getHeader("User-Agent");
        }

        AuditLogRecord logRecord = new AuditLogRecord();
        logRecord.setCreateTime(System.currentTimeMillis());
        logRecord.setIpAddress(remoteAddrResolver.getRemoteAddr(httpRequest));
        if (currentUser != null) {
            logRecord.setCustomerId(currentUser.getCustomerId());
            logRecord.setLogin(currentUser.getLogin());
            logRecord.setUserId(currentUser.getId());
        } else {
            // Do not attribute anonymous/failed logins to tenant 1; AuditFilter resolves the login's tenant if known.
            if (requestedLogin != null) {
                logRecord.setLogin(requestedLogin);
            }
        }
        if (this.response.getStatus() == 200) {
            if (checkResponse) {
                final byte[] content = this.response.getContent();
                if (content != null && content.length > 0) {
                    try {
                        final Response response = OBJECT_MAPPER.readValue(content, Response.class);
                        if (response == null || response.getStatus() != Response.ResponseStatus.OK) {
                            logRecord.setErrorCode(1);
                        } else {
                            logRecord.setErrorCode(0);
                        }
                    } catch (IOException parseErr) {
                        logRecord.setErrorCode(0);
                    }
                } else {
                    logRecord.setErrorCode(0);
                }
            } else {
                logRecord.setErrorCode(0);
            }
        } else {
            logRecord.setErrorCode(2);
        }
        if (payload) {
            logRecord.setPayload(payloadString);
        }
        logRecord.setAction(action);

        return logRecord;
    }

    private static final java.util.Set<String> SENSITIVE_KEYS = java.util.Set.of(
            "newPassword",
            "oldPassword",
            "password",
            "confirm",
            "wifiPassword",
            "twoFactorSecret",
            "authToken",
            "passwordResetToken"
    );

    private boolean needStripPassword(String action) {
        return "plugin.audit.action.user.login".equals(action) ||
               "plugin.audit.action.jwt.login".equals(action) ||
               "plugin.audit.action.password.changed".equals(action) ||
               "plugin.audit.action.password.reset".equals(action) ||
               "plugin.audit.action.update.configuration".equals(action) ||
               "plugin.audit.action.copy.configuration".equals(action) ||
               "plugin.audit.action.update.user".equals(action);
    }

    private class StripPasswordResponse {
        String result;
        String login;
    }

    private StripPasswordResponse stripPassword(String jsonPayload) {
        StripPasswordResponse response = new StripPasswordResponse();
        response.result = jsonPayload;
        try {
            JSONObject jsonObject = new JSONObject(jsonPayload);
            boolean dirty = redactSensitiveFields(jsonObject);
            if (dirty) {
                response.result = jsonObject.toString();
            }
            if (jsonObject.has("login")) {
                response.login = jsonObject.optString("login", null);
            }
        } catch (JSONException e) {
            // Never log unparseable bodies of password-bearing endpoints in cleartext
            response.result = "[redacted unparseable payload]";
        }
        return response;
    }

    private static boolean redactSensitiveFields(Object node) {
        boolean dirty = false;
        if (node instanceof JSONObject obj) {
            for (String key : obj.keySet()) {
                if (SENSITIVE_KEYS.contains(key)) {
                    obj.put(key, "******");
                    dirty = true;
                } else {
                    Object child = obj.opt(key);
                    if (child instanceof JSONObject || child instanceof org.json.JSONArray) {
                        if (redactSensitiveFields(child)) {
                            dirty = true;
                        }
                    }
                }
            }
        } else if (node instanceof org.json.JSONArray arr) {
            for (int i = 0; i < arr.length(); i++) {
                Object child = arr.opt(i);
                if (child instanceof JSONObject || child instanceof org.json.JSONArray) {
                    if (redactSensitiveFields(child)) {
                        dirty = true;
                    }
                }
            }
        }
        return dirty;
    }
}
