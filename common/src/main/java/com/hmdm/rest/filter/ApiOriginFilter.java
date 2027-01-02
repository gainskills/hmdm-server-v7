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

package com.hmdm.rest.filter;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.hmdm.util.StringUtil;
import jakarta.inject.Named;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.FilterConfig;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * <p>Browser CORS policy for the core REST API. This is not an authentication boundary.</p>
 *
 * @author isv
 */
@Singleton
public class ApiOriginFilter implements Filter {
    private static final String METHODS = "GET, POST, DELETE, PUT";
    private static final String HEADERS = "Content-Type, api_key, Authorization";
    private static final Set<String> ALLOWED_METHODS = Set.of("GET", "POST", "DELETE", "PUT");
    private static final Set<String> ALLOWED_HEADERS = Set.of("content-type", "api_key", "authorization");
    private Set<String> allowedOrigins = Set.of("*");
    private boolean configured;

    public ApiOriginFilter() {
    }

    @Inject
    public ApiOriginFilter(@Named("cors.allowed.origins") String origins) throws ServletException {
        // Production-stage Guice creates this singleton before Initializer publishes startup success.
        configure(origins);
    }

    /**
     * doFilter
     */
    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest req = (HttpServletRequest) request;
        HttpServletResponse res = (HttpServletResponse) response;
        String origin = req.getHeader("Origin");
        boolean wildcard = allowedOrigins.contains("*");
        boolean allowed = wildcard || allowedOrigins.contains(origin == null ? "" : origin);
        if (!wildcard) {
            res.addHeader("Vary", "Origin");
        }

        // MainRestModule puts these routes' IP restrictions ahead of this filter.
        // Other routes retain their downstream policies, including external/legacy plugin filters.
        String path = req.getServletPath();
        boolean coreRoute = path != null && (path.startsWith("/rest/public/") || path.startsWith("/rest/private/"));
        String requestedMethod = req.getHeader("Access-Control-Request-Method");
        boolean preflight = coreRoute && "OPTIONS".equals(req.getMethod()) && origin != null && requestedMethod != null;
        if (preflight) {
            res.addHeader("Vary", "Access-Control-Request-Method, Access-Control-Request-Headers");
            if (!allowed || !ALLOWED_METHODS.contains(requestedMethod)
                    || !allowsHeaders(req)) {
                res.setStatus(HttpServletResponse.SC_FORBIDDEN);
                return;
            }
        }
        if (allowed) {
            res.setHeader("Access-Control-Allow-Origin", wildcard ? "*" : origin);
            res.setHeader("Access-Control-Allow-Methods", METHODS);
            res.setHeader("Access-Control-Allow-Headers", HEADERS);
        }
        if (preflight) {
            res.setStatus(HttpServletResponse.SC_NO_CONTENT);
            return;
        }
        chain.doFilter(request, response);
    }

    private boolean allowsHeaders(HttpServletRequest req) {
        java.util.Enumeration<String> headerValues = req.getHeaders("Access-Control-Request-Headers");
        if (headerValues == null) {
            return allowsHeaderValue(req.getHeader("Access-Control-Request-Headers"));
        }
        while (headerValues.hasMoreElements()) {
            if (!allowsHeaderValue(headerValues.nextElement())) return false;
        }
        return true;
    }

    private boolean allowsHeaderValue(String headers) {
        if (headers == null || headers.isBlank()) return true;
        for (String header : headers.split(",", -1)) {
            if (!ALLOWED_HEADERS.contains(header.trim().toLowerCase(Locale.ROOT))) return false;
        }
        return true;
    }

    /**
     * destroy
     */
    @Override
    public void destroy() {
    }

    /**
     * init
     */
    @Override
    public void init(FilterConfig filterConfig) throws ServletException {
        // Retain normal servlet initialization for non-Guice callers using the public no-arg constructor.
        if (!configured) configure(filterConfig.getServletContext().getInitParameter("cors.allowed.origins"));
    }

    private void configure(String value) throws ServletException {
        // An explicit list can start and end with different unresolved placeholders.
        String setting = value != null && value.contains(",") ? value : StringUtil.resolveParameter(value, "*");
        if (setting.equals("*")) {
            allowedOrigins = Set.of("*");
            configured = true;
            return;
        }
        Set<String> origins = new HashSet<>();
        for (String entry : setting.split(",", -1)) {
            String origin = entry.trim();
            try {
                URI uri = URI.create(origin);
                if (origin.endsWith(":")
                        || !("https".equals(uri.getScheme()) || "http".equals(uri.getScheme()))
                        || uri.getHost() == null || uri.getRawUserInfo() != null
                        || (uri.getRawPath() != null && !uri.getRawPath().isEmpty())
                        || uri.getRawQuery() != null || uri.getRawFragment() != null
                        || uri.getPort() > 65535 || uri.getPort() == 0) {
                    throw new IllegalArgumentException();
                }
            } catch (IllegalArgumentException invalid) {
                // Do not echo configuration values into startup diagnostics.
                throw new ServletException("cors.allowed.origins must be '*' or comma-separated HTTP(S) origins without paths");
            }
            origins.add(origin);
        }
        allowedOrigins = Set.copyOf(origins);
        configured = true;
    }
}
