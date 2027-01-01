package com.hmdm.security.jwt.rest;

import com.hmdm.persistence.UnsecureDAO;
import com.hmdm.persistence.domain.User;
import com.hmdm.rest.json.UserCredentials;
import com.hmdm.security.jwt.TokenProvider;
import com.hmdm.util.BackgroundTaskRunnerService;
import org.junit.jupiter.api.Test;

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
