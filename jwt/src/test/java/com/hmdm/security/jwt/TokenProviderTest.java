package com.hmdm.security.jwt;

import com.hmdm.persistence.domain.User;
import com.hmdm.persistence.UnsecureDAO;
import com.hmdm.security.SecurityContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import static org.mockito.Mockito.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TokenProviderTest {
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
        assertFalse(tokens.validateToken(new TokenProvider("unit-test-secret", "-60", "120").createToken(user, null)));
        String token = tokens.createToken(user, true);
        assertTrue(tokens.validateToken(token));
        assertEquals(user.getLogin(), tokens.getAuthentication(token).getLogin());
        assertEquals(user.getAuthToken(), tokens.getAuthentication(token).getAuthToken());
        User parsed = tokens.parseValidToken(token);
        assertNotNull(parsed);
        assertEquals(user.getLogin(), parsed.getLogin());
        assertEquals(user.getAuthToken(), parsed.getAuthToken());
        assertNull(new TokenProvider("different-key", "", "").parseValidToken(token));
        assertFalse(new TokenProvider("different-key", "", "").validateToken(token));
        assertFalse(tokens.validateToken(new TokenProvider("unit-test-secret", "-60", "120").createToken(user, false)));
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
