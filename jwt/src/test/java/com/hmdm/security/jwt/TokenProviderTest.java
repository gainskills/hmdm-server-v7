package com.hmdm.security.jwt;

import com.hmdm.persistence.domain.User;
import com.hmdm.persistence.UnsecureDAO;
import com.hmdm.persistence.UserDAO;
import com.hmdm.persistence.domain.UserRole;
import com.hmdm.persistence.domain.UserRolePermission;
import com.hmdm.rest.filter.AuthFilter;
import com.hmdm.security.SecurityContext;
import com.hmdm.session.IHmdmSessionProvider;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import static org.mockito.Mockito.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class TokenProviderTest {
    @Test void rejectedTokensKeepParserDetailsOutOfDiagnostics() {
        var logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger("JWTAuth");
        var previous = logger.getLevel();
        var events = new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
        events.start();
        logger.addAppender(events);
        try {
            logger.setLevel(ch.qos.logback.classic.Level.TRACE);
            assertNull(new TokenProvider("unit-test-secret", "60", "120").parseValidToken("private-test-value"));
            assertFalse(events.list.isEmpty());
            for (var event : events.list) {
                assertNull(event.getThrowableProxy());
                assertFalse(event.getFormattedMessage().contains("private-test-value"));
            }
        } finally {
            logger.detachAppender(events);
            logger.setLevel(previous);
            events.stop();
        }
    }

    @Test void bearerFilterScopesTheUserToTheRequestAndRejectsRevokedSessions() throws Exception {
        var tokens = new TokenProvider("unit-test-secret", "60", "120");
        var users = mock(UnsecureDAO.class);
        var request = mock(HttpServletRequest.class);
        var response = mock(HttpServletResponse.class);
        var user = new User();
        user.setLogin("test");
        user.setAuthToken("session");
        when(users.findByLoginOrEmail("test")).thenReturn(user);
        when(request.getHeader("Authorization")).thenReturn("Bearer " + tokens.createToken(user, null));
        var filter = new JWTFilter(tokens, users);
        FilterChain chain = mock(FilterChain.class);
        doAnswer(call -> {
            assertSame(user, SecurityContext.get().getCurrentUser().orElseThrow());
            return null;
        }).when(chain).doFilter(request, response);
        filter.doFilter(request, response, chain);
        assertNull(SecurityContext.get());
        verify(response, never()).sendError(anyInt());

        user.setAuthToken("new-session");
        filter.doFilter(request, response, chain);
        verify(response).sendError(403);
        verify(chain, times(1)).doFilter(request, response);
        assertNull(SecurityContext.get());
    }

    @Test void roundTripsAuthenticatedUserAndChecksExpiration() throws Exception {
        var user = new User();
        user.setLogin("test");
        user.setAuthToken("test-session");
        var tokens = new TokenProvider("unit-test-secret", "60", "120");
        assertNull(tokens.parseValidToken(new TokenProvider("unit-test-secret", "-60", "120").createToken(user, null)));
        String token = tokens.createToken(user, true);
        User parsed = tokens.parseValidToken(token);
        assertNotNull(parsed);
        assertEquals(user.getLogin(), parsed.getLogin());
        assertEquals(user.getAuthToken(), parsed.getAuthToken());
        assertNull(new TokenProvider("different-key", "", "").parseValidToken(token));
        assertNull(tokens.parseValidToken(new TokenProvider("unit-test-secret", "-60", "120").createToken(user, false)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"GET", "POST", "PUT", "DELETE"})
    void bearerOnlyAccessUsesCurrentDatabaseIdentityWithoutBrowserSession(String method) throws Exception {
        var tokens = new TokenProvider("unit-test-secret", "60", "120");
        var issuedUser = new User();
        issuedUser.setLogin("automation");
        issuedUser.setAuthToken("current-generation");
        issuedUser.setCustomerId(10);
        var dbUser = new User();
        dbUser.setLogin("automation");
        dbUser.setAuthToken("current-generation");
        dbUser.setCustomerId(20);
        dbUser.setTwoFactor(true);
        var role = new UserRole();
        var read = new UserRolePermission();
        read.setName("devices");
        role.setPermissions(List.of(read));
        dbUser.setUserRole(role);
        var users = mock(UnsecureDAO.class);
        when(users.findByLoginOrEmail("automation")).thenReturn(dbUser);
        var sessions = mock(IHmdmSessionProvider.class);
        var auth = new AuthFilter(mock(UserDAO.class), sessions);
        var request = mock(HttpServletRequest.class);
        when(request.getMethod()).thenReturn(method);
        when(request.getHeader("Authorization")).thenReturn("Bearer " + tokens.createToken(issuedUser, false));
        var response = mock(HttpServletResponse.class);
        var reached = new AtomicInteger();
        FilterChain application = (req, res) -> {
            reached.incrementAndGet();
            var security = SecurityContext.get();
            assertSame(dbUser, security.getCurrentUser().orElseThrow());
            assertEquals(20, security.getCurrentCustomerId().orElseThrow());
            assertTrue(security.hasPermission("devices"));
            assertFalse(security.hasPermission("settings"));
            assertFalse(security.isSuperAdmin());
        };
        try {
            new JWTFilter(tokens, users).doFilter(request, response,
                    (req, res) -> auth.doFilter(req, res, application));
            assertEquals(1, reached.get());
            verifyNoInteractions(sessions);
            verify(response, never()).sendError(anyInt());
            assertNull(SecurityContext.get());
        } finally {
            SecurityContext.release();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "malformed", "expired", "wrong-key", "revoked", "deleted", "reset-required"})
    void bearerAndSessionFiltersDenyInvalidOrDisabledCredentials(String state) throws Exception {
        var tokens = new TokenProvider("unit-test-secret", "60", "120");
        var user = new User();
        user.setLogin("automation");
        user.setAuthToken("current-generation");
        String token = switch (state) {
            case "malformed" -> "not-a-token";
            case "expired" -> new TokenProvider("unit-test-secret", "-60", "120").createToken(user, false);
            case "wrong-key" -> new TokenProvider("other-test-secret", "60", "120").createToken(user, false);
            default -> tokens.createToken(user, false);
        };
        if (state.equals("revoked")) user.setAuthToken("replaced-generation");
        if (state.equals("reset-required")) user.setPasswordReset(true);
        var users = mock(UnsecureDAO.class);
        when(users.findByLoginOrEmail("automation")).thenReturn(state.equals("deleted") ? null : user);
        var request = mock(HttpServletRequest.class);
        when(request.getHeader("Authorization")).thenReturn(state.equals("missing") ? null : "Bearer " + token);
        var response = mock(HttpServletResponse.class);
        var application = mock(FilterChain.class);
        var auth = new AuthFilter(mock(UserDAO.class), mock(IHmdmSessionProvider.class));
        try {
            new JWTFilter(tokens, users).doFilter(request, response,
                    (req, res) -> auth.doFilter(req, res, application));
            verify(response).sendError(403);
            verifyNoInteractions(application);
            assertNull(SecurityContext.get());
        } finally {
            SecurityContext.release();
        }
    }

    @Test void unresolvedPlaceholdersDoNotDerivePredictableKeyOrCrash() {
        var user = new User();
        user.setLogin("test");
        user.setAuthToken("session");
        var providerWithPlaceholders = new TokenProvider("${jwt.secretkey}", "${jwt.validity}", "${jwt.validityrememberme}");
        var forgedWithLiteral = new TokenProvider("${jwt.secretkey}", "60", "120");
        // Two providers initialized with unresolved placeholders must get distinct ephemeral keys
        String token = providerWithPlaceholders.createToken(user, false);
        assertNotNull(providerWithPlaceholders.parseValidToken(token));
        assertNull(forgedWithLiteral.parseValidToken(token));
    }
}
