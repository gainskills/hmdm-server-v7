package com.hmdm.rest.resource;

import com.hmdm.persistence.*;
import com.hmdm.persistence.domain.*;
import com.hmdm.rest.json.Response;
import com.hmdm.service.EmailService;
import com.hmdm.session.*;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PasswordResetResourceTest {
    static class Fixture {
        final UnsecureDAO dao = mock(UnsecureDAO.class);
        final CommonDAO common = mock(CommonDAO.class);
        final EmailService mail = mock(EmailService.class);
        final IHmdmSessionProvider sessions = mock(IHmdmSessionProvider.class);
        final IHmdmSession session = mock(IHmdmSession.class);
        final HttpServletRequest req = mock(HttpServletRequest.class);
        final User user = new User();
        final PasswordResetResource resource = new PasswordResetResource(common,dao,mail,"https://example.test/mdm",sessions);
        Fixture() {
            user.setId(7); user.setCustomerId(1); user.setEmail("test@example.test");
            user.setPasswordResetToken("link"); user.setAuthToken("old");
            when(dao.findValidPasswordResetUser(eq("link"),anyLong())).thenReturn(user);
            when(dao.findByLoginOrEmail("test")).thenReturn(user);
            when(mail.isConfigured()).thenReturn(true);
            when(sessions.getSession(req)).thenReturn(session);
            when(session.getUser()).thenReturn(user);
        }
        User request() { User u = new User(); u.setPasswordResetToken("link"); u.setNewPassword("5F4DCC3B5AA765D61D8327DEB882CF99"); return u; }
    }
    @Test void sameTokenHasOneConsumerAndOnlyWinnerUpdatesSession() throws Exception {
        Fixture f = new Fixture();
        CyclicBarrier lookedUp = new CyclicBarrier(2);
        when(f.dao.findValidPasswordResetUser(eq("link"),anyLong())).thenAnswer(i -> { lookedUp.await(10,TimeUnit.SECONDS); return f.user; });
        AtomicBoolean consumed = new AtomicBoolean();
        when(f.dao.consumePasswordResetToken(any(),anyString(),anyString(),anyLong())).thenAnswer(i -> consumed.compareAndSet(false,true));
        try(var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> f.resource.updatePassword(f.request(),f.req));
            var b = pool.submit(() -> f.resource.updatePassword(f.request(),f.req));
            var results = List.of(a.get(10,TimeUnit.SECONDS).getStatus(),b.get(10,TimeUnit.SECONDS).getStatus());
            assertEquals(1,results.stream().filter(s -> s == Response.ResponseStatus.OK).count());
        }
        verify(f.session,times(1)).setUser(any());
        verify(f.dao,never()).setUserNewPasswordUnsecure(any());
    }
    @Test void replacedOrExpiredTokenNeverUpdatesSessionAndSettingsAgree() {
        Fixture f = new Fixture();
        assertEquals(Response.ResponseStatus.ERROR,f.resource.updatePassword(f.request(),f.req).getStatus());
        verify(f.session,never()).setUser(any());
        when(f.dao.findValidPasswordResetUser(eq("link"),anyLong())).thenReturn(null);
        assertEquals(Response.ResponseStatus.ERROR,f.resource.getSettings("link").getStatus());
        assertEquals(Response.ResponseStatus.ERROR,f.resource.updatePassword(f.request(),f.req).getStatus());
    }
    @Test void recoveryResendAdmissionIsAtomicAndSuppressionDoesNotSend() {
        Fixture f = new Fixture();
        AtomicBoolean admitted = new AtomicBoolean();
        when(f.dao.issuePasswordRecoveryToken(any(),anyString(),anyLong())).thenAnswer(i -> admitted.compareAndSet(false,true));
        assertEquals(Response.ResponseStatus.OK,f.resource.recover("test").getStatus());
        assertEquals(Response.ResponseStatus.OK,f.resource.recover("test").getStatus());
        assertEquals(Response.ResponseStatus.OK,f.resource.recover("absent").getStatus());
        verify(f.mail,times(1)).sendEmail(any(),any(),any());
    }
    @Test void crossAccountResetLeavesOtherSessionUntouched() {
        Fixture f = new Fixture();
        User other = new User(); other.setId(8); other.setAuthToken("other");
        when(f.session.getUser()).thenReturn(other);
        when(f.dao.consumePasswordResetToken(any(),anyString(),anyString(),anyLong())).thenReturn(true);
        assertEquals(Response.ResponseStatus.OK,f.resource.updatePassword(f.request(),f.req).getStatus());
        assertEquals("other",other.getAuthToken());
        verify(f.session,never()).setUser(any());
    }
}
