package com.hmdm.rest.resource;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.hmdm.auth.IHmdmAuth;
import com.hmdm.persistence.CustomerDAO;
import com.hmdm.persistence.UnsecureDAO;
import com.hmdm.persistence.domain.Settings;
import com.hmdm.persistence.domain.User;
import com.hmdm.rest.json.Response;
import com.hmdm.rest.json.UserCredentials;
import com.hmdm.service.RsaKeyService;
import com.hmdm.session.IHmdmSession;
import com.hmdm.session.IHmdmSessionProvider;
import com.hmdm.util.BackgroundTaskRunnerService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AuthResourceTest {
    @Test
    void malformedEncryptedPasswordReturnsGenericFailure() throws Exception {
        Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> events = new ListAppender<>();
        events.start();
        root.addAppender(events);
        try {
            for (boolean exists : new boolean[]{true, false}) {
                for (String encoded : new String[]{"!malformed-credential!", "YmFkLWNpcGhlcnRleHQ="}) {
                    IHmdmAuth auth = mock(IHmdmAuth.class);
                    if (exists) when(auth.findUser("synthetic-login")).thenReturn(new User());
                    // Even a permissive external auth engine must not receive a failed decryption.
                    when(auth.authenticate(any(), any())).thenReturn(true);
                    RsaKeyService rsa = mock(RsaKeyService.class);
                    IHmdmSessionProvider sessions = mock(IHmdmSessionProvider.class);
                    AuthResource resource = new AuthResource(mock(UnsecureDAO.class), null, null, null,
                            null, rsa, false, true, sessions, auth);
                    Response response = assertDoesNotThrow(() -> resource.login(credentials(encoded),
                            mock(HttpServletRequest.class), mock(HttpServletResponse.class)));
                    assertEquals(Response.ResponseStatus.ERROR, response.getStatus());
                    assertEquals(Response.ERROR().getMessage(), response.getMessage());
                    verifyNoInteractions(sessions);
                    verify(auth, never()).authenticate(any(), any());
                }
            }
            for (ILoggingEvent event : events.list) {
                assertFalse(event.getFormattedMessage().contains("malformed-credential"));
                assertFalse(event.getFormattedMessage().contains("YmFkLWNpcGhlcnRleHQ="));
                assertFalse(event.getFormattedMessage().contains("synthetic-login"));
            }
        } finally {
            root.detachAppender(events);
            events.stop();
        }
    }

    @Test
    void browserLoginUsesPreparedSnapshotWithoutPasswordWritesAndPreservesOptions() throws Exception {
        User snapshot = user();
        User prepared = user();
        prepared.setAuthToken("winning-token");
        prepared.setPasswordReset(true);
        prepared.setPasswordResetToken("required-reset");
        snapshot.setPasswordReset(true);
        snapshot.setPasswordResetToken("required-reset");
        UnsecureDAO dao = mock(UnsecureDAO.class, invocation -> switch (invocation.getMethod().getName()) {
            case "ensureAuthToken" -> prepared;
            case "isSingleCustomer" -> true;
            case "setUserNewPasswordUnsecure" -> throw new AssertionError("Login must not write passwords");
            default -> RETURNS_DEFAULTS.answer(invocation);
        });
        IHmdmAuth auth = mock(IHmdmAuth.class);
        when(auth.findUser("synthetic-login")).thenReturn(snapshot);
        when(auth.authenticate(snapshot, "encoded-password")).thenReturn(true);
        Settings settings = new Settings();
        settings.setTwoFactor(true);
        settings.setIdleLogout(321);
        when(dao.getSettings(10)).thenReturn(settings);
        IHmdmSessionProvider sessions = mock(IHmdmSessionProvider.class);
        IHmdmSession old = mock(IHmdmSession.class);
        IHmdmSession next = mock(IHmdmSession.class);
        when(sessions.getSession(any())).thenReturn(old);
        when(sessions.getOrCreateSession(any(), any(), eq(true))).thenReturn(next);
        AuthResource resource = new AuthResource(dao, mock(CustomerDAO.class), dao,
                mock(BackgroundTaskRunnerService.class), null, null, false, false, sessions, auth);
        Response response = resource.login(credentials("encoded-password"), mock(HttpServletRequest.class),
                mock(HttpServletResponse.class));
        assertEquals(Response.ResponseStatus.OK, response.getStatus());
        ArgumentCaptor<User> issued = ArgumentCaptor.forClass(User.class);
        verify(next).setUser(issued.capture());
        User user = issued.getValue();
        assertEquals("winning-token", user.getAuthToken());
        assertTrue(user.isPasswordReset());
        assertEquals("required-reset", user.getPasswordResetToken());
        assertTrue(user.isTwoFactor());
        assertTrue(user.isSingleCustomer());
        assertEquals(321, user.getIdleLogout());
        assertNull(user.getPassword());
        verify(next).setTwoFactorNeeded(true);
        verify(old).invalidate();
    }

    @Test
    void stalePreparedAccountCannotCreateBrowserSession() throws Exception {
        User snapshot = user();
        UnsecureDAO dao = mock(UnsecureDAO.class);
        IHmdmAuth auth = mock(IHmdmAuth.class);
        when(auth.findUser("synthetic-login")).thenReturn(snapshot);
        when(auth.authenticate(snapshot, "encoded-password")).thenReturn(true);
        IHmdmSessionProvider sessions = mock(IHmdmSessionProvider.class);
        AuthResource resource = new AuthResource(dao, null, dao, mock(BackgroundTaskRunnerService.class),
                null, null, false, false, sessions, auth);
        assertEquals(Response.ResponseStatus.ERROR, resource.login(credentials("encoded-password"),
                mock(HttpServletRequest.class), mock(HttpServletResponse.class)).getStatus());
        verifyNoInteractions(sessions);
    }

    private static User user() {
        User user = new User();
        user.setId(7);
        user.setCustomerId(10);
        user.setPassword("stored-password");
        return user;
    }

    private static UserCredentials credentials(String password) {
        UserCredentials credentials = new UserCredentials();
        credentials.setLogin("synthetic-login");
        credentials.setPassword(password);
        return credentials;
    }
}
