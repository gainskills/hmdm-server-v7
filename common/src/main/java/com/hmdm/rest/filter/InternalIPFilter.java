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
import jakarta.inject.Named;
import jakarta.servlet.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;

@Singleton
public class InternalIPFilter implements Filter {

    BaseIPFilter filter;

    /**
     * <p>Headers added by reverse proxies.</p>
     */
    private static final String[] FORWARDING_HEADERS = {"X-Real-IP", "X-Forwarded-For", "Forwarded"};

    public InternalIPFilter() {
    }

    @Inject
    public InternalIPFilter(@Named("internal.source.ip") String sourceIp) {
        filter = new BaseIPFilter(sourceIp, "", "");
    }

    public void init(FilterConfig filterConfig) throws ServletException {
    }

    public void destroy() {
    }

    public void doFilter(ServletRequest servletRequest, ServletResponse servletResponse, FilterChain filterChain) throws IOException, ServletException {
        // The internal API is called directly (internal.url). A request with forwarding headers came through a reverse
        // proxy, i.e. from outside: the proxy's local address or a spoofed X-Real-IP must not pass the whitelist
        if (isForwarded((HttpServletRequest) servletRequest)) {
            ((HttpServletResponse)servletResponse).sendError(403);
            return;
        }
        if (filter != null && !filter.match((HttpServletRequest) servletRequest)) {
            ((HttpServletResponse)servletResponse).sendError(403);
            return;
        }
        filterChain.doFilter(servletRequest, servletResponse);
    }

    /**
     * <p>Checks if the request came through a reverse proxy (has any forwarding header).</p>
     */
    static boolean isForwarded(HttpServletRequest request) {
        for (String header : FORWARDING_HEADERS) {
            if (request.getHeader(header) != null) {
                return true;
            }
        }
        return false;
    }
}
