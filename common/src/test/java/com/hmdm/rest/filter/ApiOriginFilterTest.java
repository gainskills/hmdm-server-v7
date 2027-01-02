package com.hmdm.rest.filter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.FilterConfig;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ApiOriginFilterTest {
    private final HttpServletRequest request = mock(HttpServletRequest.class);
    private final HttpServletResponse response = mock(HttpServletResponse.class);
    private final FilterChain chain = mock(FilterChain.class);

    private ApiOriginFilter filter(String origins) throws Exception {
        var context = mock(ServletContext.class);
        when(context.getInitParameter("cors.allowed.origins")).thenReturn(origins);
        var config = mock(FilterConfig.class);
        when(config.getServletContext()).thenReturn(context);
        var filter = new ApiOriginFilter();
        filter.init(config);
        when(request.getMethod()).thenReturn("GET");
        when(request.getServletPath()).thenReturn("/rest/private/devices");
        return filter;
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "${CORS_ALLOWED_ORIGINS}", "*"})
    void legacyConfigurationKeepsWildcard(String origins) throws Exception {
        filter(origins).doFilter(request, response, chain);
        verify(response).setHeader("Access-Control-Allow-Origin", "*");
        verify(response, never()).setHeader(eq("Access-Control-Allow-Credentials"), anyString());
        verify(chain).doFilter(request, response);
    }

    @Test
    void explicitListReflectsOnlyTheMatchingOriginAndPreservesVary() throws Exception {
        var filter = filter("https://mdm.example.com, https://admin.example.com:8443");
        when(request.getHeader("Origin")).thenReturn("https://admin.example.com:8443");
        filter.doFilter(request, response, chain);
        verify(response).setHeader("Access-Control-Allow-Origin", "https://admin.example.com:8443");
        verify(response).addHeader("Vary", "Origin");
        verify(response, never()).setHeader(eq("Vary"), anyString());
        verify(chain).doFilter(request, response);
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://mdm.example.com.evil.test", "http://mdm.example.com",
            "https://mdm.example.com:8443", "null", "https://mdm.example.com/path"})
    void otherOriginsReceiveNoCorsPermissionButStillUseNormalAuthorization(String origin) throws Exception {
        var filter = filter("https://mdm.example.com");
        when(request.getHeader("Origin")).thenReturn(origin);
        filter.doFilter(request, response, chain);
        verify(response, never()).setHeader(eq("Access-Control-Allow-Origin"), anyString());
        verify(response).addHeader("Vary", "Origin");
        verify(chain).doFilter(request, response);
    }

    @Test
    void nativeRequestWithoutOriginStillReachesTheApplication() throws Exception {
        filter("https://mdm.example.com").doFilter(request, response, chain);
        verify(response, never()).setHeader(eq("Access-Control-Allow-Origin"), anyString());
        verify(chain).doFilter(request, response);
    }

    @ParameterizedTest
    @ValueSource(strings = {"${PRIMARY},https://admin.example.com,${SECONDARY}", "https://*.example.com", "*,https://mdm.example.com", "null", ",",
            "https://mdm.example.com/path", "https://user@mdm.example.com", "https://mdm.example.com?x=1", "https://mdm.example.com:"})
    void invalidExplicitConfigurationDoesNotFallBackToWildcard(String origins) {
        assertThrows(ServletException.class, () -> filter(origins));
    }

    @Test
    void allowedPreflightCompletesWithoutInvokingAnApplication() throws Exception {
        var filter = filter("https://mdm.example.com");
        when(request.getMethod()).thenReturn("OPTIONS");
        when(request.getHeader("Origin")).thenReturn("https://mdm.example.com");
        when(request.getHeader("Access-Control-Request-Method")).thenReturn("POST");
        when(request.getHeader("Access-Control-Request-Headers")).thenReturn("content-type, AUTHORIZATION, api_key");
        filter.doFilter(request, response, chain);
        verify(response).setStatus(204);
        verify(response).setHeader("Access-Control-Allow-Methods", "GET, POST, DELETE, PUT");
        verifyNoInteractions(chain);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Origin", "Method", "Headers"})
    void deniedPreflightNeverInvokesTheApplication(String denied) throws Exception {
        var filter = filter("https://mdm.example.com");
        when(request.getMethod()).thenReturn("OPTIONS");
        when(request.getHeader("Origin")).thenReturn(denied.equals("Origin") ? "https://evil.test" : "https://mdm.example.com");
        when(request.getHeader("Access-Control-Request-Method")).thenReturn(denied.equals("Method") ? "PATCH" : "GET");
        when(request.getHeader("Access-Control-Request-Headers")).thenReturn(denied.equals("Headers") ? "X-Unknown" : "Authorization");
        filter.doFilter(request, response, chain);
        verify(response).setStatus(403);
        verifyNoInteractions(chain);
    }

    @Test
    void deniedPreflightRejectsDisallowedHeaderInSecondHeaderLine() throws Exception {
        var filter = filter("https://mdm.example.com");
        when(request.getMethod()).thenReturn("OPTIONS");
        when(request.getHeader("Origin")).thenReturn("https://mdm.example.com");
        when(request.getHeader("Access-Control-Request-Method")).thenReturn("GET");
        when(request.getHeaders("Access-Control-Request-Headers"))
                .thenReturn(java.util.Collections.enumeration(java.util.List.of("Authorization", "X-Unknown")));
        filter.doFilter(request, response, chain);
        verify(response).setStatus(403);
        verifyNoInteractions(chain);
    }

    @Test
    void ordinaryOptionsAndLegacyRoutesKeepTheirDownstreamPolicies() throws Exception {
        var filter = filter("*");
        when(request.getMethod()).thenReturn("OPTIONS");
        filter.doFilter(request, response, chain);
        verify(chain).doFilter(request, response);
        clearInvocations(chain);
        when(request.getHeader("Origin")).thenReturn("https://mdm.example.com");
        when(request.getHeader("Access-Control-Request-Method")).thenReturn("GET");
        when(request.getServletPath()).thenReturn("/rest/plugins/deviceinfo/deviceinfo/public/device");
        filter.doFilter(request, response, chain);
        verify(chain).doFilter(request, response);
    }
}
