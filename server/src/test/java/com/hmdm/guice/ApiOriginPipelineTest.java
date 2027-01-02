package com.hmdm.guice;

import com.google.inject.Guice;
import com.google.inject.servlet.GuiceFilter;
import com.google.inject.servlet.ServletModule;
import com.hmdm.guice.module.MainRestModule;
import com.hmdm.persistence.UserDAO;
import com.hmdm.rest.filter.AuthFilter;
import com.hmdm.rest.filter.HstsFilter;
import com.hmdm.rest.filter.PanelUIIPFilter;
import com.hmdm.session.IHmdmSessionProvider;
import jakarta.servlet.FilterChain;
import jakarta.servlet.FilterConfig;
import jakarta.servlet.ServletContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.mockito.Mockito.*;

class ApiOriginPipelineTest {
    private GuiceFilter pipeline;

    @Test
    void hstsPrecedesPanelAndGuice() throws Exception {
        String xml = java.nio.file.Files.readString(java.nio.file.Path.of("src/main/web/WEB-INF/web.xml"));
        String mappings = xml.substring(xml.indexOf("<filter-mapping>"));
        int hsts = mappings.indexOf("<filter-name>HstsFilter</filter-name>");
        int panel = mappings.indexOf("<filter-name>PanelUIIPFilter</filter-name>");
        org.junit.jupiter.api.Assertions.assertTrue(hsts >= 0 && hsts < panel && panel < mappings.indexOf("<filter-name>guice-filter</filter-name>"));
    }

    @AfterEach
    void destroyPipeline() {
        if (pipeline != null) pipeline.destroy();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/rest/private/devices", "/rest/public/auth/login"})
    void preflightRespectsTheRouteIpRestriction(String path) throws Exception {
        run(path, "OPTIONS", "198.51.100.1", 403);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/rest/private/devices", "/rest/public/auth/login"})
    void allowedPreflightDoesNotRequireAuthentication(String path) throws Exception {
        run(path, "OPTIONS", "203.0.113.10", 204);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/mdm"})
    void actualPrivateRequestStillRequiresASession(String contextPath) throws Exception {
        run("/rest/private/devices", "GET", "203.0.113.10", 403, contextPath);
    }

    private void run(String path, String method, String ip, int expected) throws Exception {
        run(path, method, ip, expected, "/mdm");
    }

    private void run(String path, String method, String ip, int expected, String contextPath) throws Exception {
        var context = mock(ServletContext.class);
        when(context.getInitParameter("cors.allowed.origins")).thenReturn("https://admin.example.com");
        var config = mock(FilterConfig.class);
        when(config.getServletContext()).thenReturn(context);
        Guice.createInjector(new MainRestModule(), new ServletModule() {
            @Override protected void configureServlets() {
                bindConstant().annotatedWith(com.google.inject.name.Names.named("cors.allowed.origins")).to("https://admin.example.com");
                bindConstant().annotatedWith(com.google.inject.name.Names.named("device.allowed.address")).to("203.0.113.10");
                bindConstant().annotatedWith(com.google.inject.name.Names.named("ui.allowed.address")).to("203.0.113.10");
                bindConstant().annotatedWith(com.google.inject.name.Names.named("proxy.addresses")).to("");
                bindConstant().annotatedWith(com.google.inject.name.Names.named("proxy.ip.header")).to("");
                bind(AuthFilter.class).toInstance(new AuthFilter(mock(UserDAO.class), mock(IHmdmSessionProvider.class)));
                filter("/rest/private/*").through(AuthFilter.class);
            }
        });
        pipeline = new GuiceFilter();
        pipeline.init(config);
        var request = mock(HttpServletRequest.class);
        var response = mock(HttpServletResponse.class);
        var terminal = mock(FilterChain.class);
        when(request.getMethod()).thenReturn(method);
        when(request.getContextPath()).thenReturn(contextPath);
        when(request.getRequestURI()).thenReturn(contextPath + path);
        when(request.getServletPath()).thenReturn(path);
        when(request.getRemoteAddr()).thenReturn(ip);
        when(request.getLocalAddr()).thenReturn("127.0.0.1");
        when(request.getHeader("Origin")).thenReturn("https://admin.example.com");
        when(request.getHeader("Access-Control-Request-Method")).thenReturn("POST");
        when(context.getInitParameter("strict.transport.security")).thenReturn("1");
        var hsts = new HstsFilter();
        hsts.init(config);
        when(context.getInitParameter("ui.allowed.address")).thenReturn("203.0.113.10");
        var panel = new PanelUIIPFilter();
        panel.init(config);
        hsts.doFilter(request, response, (req, res) ->
                panel.doFilter(req, res, (innerReq, innerRes) -> pipeline.doFilter(innerReq, innerRes, terminal)));
        if (expected == 204 || path.endsWith("/login")) verify(response).setStatus(expected);
        else verify(response).sendError(403);
        verify(response).addHeader("Strict-Transport-Security", "max-age=31536000");
        verifyNoInteractions(terminal);
    }
}
