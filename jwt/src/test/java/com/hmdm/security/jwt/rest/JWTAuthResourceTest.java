package com.hmdm.security.jwt.rest;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hmdm.persistence.UnsecureDAO;
import com.hmdm.persistence.domain.User;
import com.hmdm.rest.json.UserCredentials;
import com.hmdm.security.jwt.TokenProvider;
import com.hmdm.util.BackgroundTaskRunnerService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class JWTAuthResourceTest {
    @Test
    void headlessLoginUsesWinningTokenWithoutPasswordMutationOrTotp() {
        User snapshot = user();
        User prepared = user();
        prepared.setAuthToken("winning-token");
        prepared.setPasswordReset(true);
        prepared.setPasswordResetToken("reset-required");
        UnsecureDAO dao = mock(UnsecureDAO.class, invocation -> switch (invocation.getMethod().getName()) {
            case "findByLoginOrEmail" -> snapshot;
            case "ensureAuthToken" -> prepared;
            case "setUserNewPasswordUnsecure" -> throw new AssertionError("JWT login must not write passwords");
            default -> RETURNS_DEFAULTS.answer(invocation);
        });
        TokenProvider tokens = mock(TokenProvider.class);
        when(tokens.createToken(any(), eq(false))).thenAnswer(inv -> {
            User issued = inv.getArgument(0);
            assertEquals("winning-token", issued.getAuthToken());
            assertNull(issued.getPassword());
            assertTrue(issued.isPasswordReset());
            assertEquals("reset-required", issued.getPasswordResetToken());
            return "synthetic-jwt";
        });
        var resource = new JWTAuthResource(tokens, dao, null, mock(BackgroundTaskRunnerService.class));
        var response = resource.login(credentials());
        assertEquals(200, response.getStatus());
        assertEquals("Bearer synthetic-jwt", response.getHeaderString("Authorization"));
    }

    @Test
    void legacyPasswordDigestReturnsTheSameTokenInJsonAndBearerHeader() throws Exception {
        var dao = mock(UnsecureDAO.class);
        var prepared = user();
        prepared.setLogin("synthetic-login");
        prepared.setAuthToken("winning-token");
        when(dao.findByLoginOrEmail("synthetic-login")).thenReturn(user());
        when(dao.ensureAuthToken(any())).thenReturn(prepared);
        var tokens = new TokenProvider("compatibility-test-key", "60", "120");
        var resource = new JWTAuthResource(tokens, dao, null, mock(BackgroundTaskRunnerService.class));
        try (var response = resource.login(credentials())) {
            assertEquals(200, response.getStatus());
            var json = new ObjectMapper().valueToTree(response.getEntity());
            assertEquals(1, json.size());
            assertTrue(json.hasNonNull("id_token"));
            assertFalse(json.get("id_token").asText().isBlank());
            assertEquals("Bearer " + json.get("id_token").asText(), response.getHeaderString("Authorization"));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing-login", "missing-password", "wrong-password"})
    void invalidCredentialsCannotIssueAToken(String input) {
        var credentials = credentials();
        if (input.equals("missing-login")) credentials.setLogin(null);
        if (input.equals("missing-password")) credentials.setPassword(null);
        if (input.equals("wrong-password")) credentials.setPassword("different-password-digest");
        var dao = mock(UnsecureDAO.class);
        when(dao.findByLoginOrEmail("synthetic-login")).thenReturn(user());
        var tokens = mock(TokenProvider.class);
        var resource = new JWTAuthResource(tokens, dao, null, mock(BackgroundTaskRunnerService.class));
        try (var response = resource.login(credentials)) {
            assertEquals(input.equals("wrong-password") ? 401 : 400, response.getStatus());
            assertNull(response.getHeaderString("Authorization"));
            assertFalse(response.hasEntity());
            verifyNoInteractions(tokens);
            verify(dao, never()).ensureAuthToken(any());
        }
    }

    @Test
    void staleCredentialsCannotIssueJwt() {
        UnsecureDAO dao = mock(UnsecureDAO.class);
        when(dao.findByLoginOrEmail("synthetic-login")).thenReturn(user());
        TokenProvider tokens = mock(TokenProvider.class);
        var resource = new JWTAuthResource(tokens, dao, null, mock(BackgroundTaskRunnerService.class));
        assertEquals(401, resource.login(credentials()).getStatus());
        verifyNoInteractions(tokens);
    }

    private static User user() {
        User user = new User();
        user.setId(7);
        user.setCustomerId(10);
        user.setPassword(com.hmdm.util.PasswordUtil.getHashFromMd5("0123456789abcdef0123456789abcdef"));
        user.setTwoFactor(true);
        return user;
    }

    private static UserCredentials credentials() {
        UserCredentials credentials = new UserCredentials();
        credentials.setLogin("synthetic-login");
        credentials.setPassword("0123456789abcdef0123456789abcdef");
        return credentials;
    }
}
