package com.hmdm.rest.resource;

import com.hmdm.persistence.UnsecureDAO;
import com.hmdm.persistence.domain.User;
import com.hmdm.persistence.mapper.UserMapper;
import com.hmdm.rest.json.Response;
import com.hmdm.rest.filter.AuthFilter;
import com.hmdm.security.SecurityContext;
import com.hmdm.service.TwoFactorService;
import com.hmdm.session.IHmdmSession;
import com.hmdm.session.IHmdmSessionProvider;
import com.hmdm.session.NativeSessionProvider;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicInteger;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TwoFactorResourceTest {
    static class MutableClock extends Clock {
        long now = 1_000_000;
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId zone) { return this; }
        public Instant instant() { return Instant.ofEpochMilli(now); }
    }
    static User user(int id) {
        User u = new User(); u.setId(id); u.setCustomerId(1); u.setLogin("test");
        u.setAuthToken("generation"); u.setTwoFactorSecret("enrollment"); u.setTwoFactor(true);
        return u;
    }
    static class Fixture {
        final UnsecureDAO dao = mock(UnsecureDAO.class);
        final TwoFactorService service = mock(TwoFactorService.class);
        final IHmdmSessionProvider sessions = mock(IHmdmSessionProvider.class);
        final IHmdmSession session = mock(IHmdmSession.class);
        final HttpServletRequest req = mock(HttpServletRequest.class);
        final HttpServletResponse resp = mock(HttpServletResponse.class);
        final MutableClock clock = new MutableClock();
        final User account = user(7);
        final TwoFactorResource resource = new TwoFactorResource(dao, service, sessions, "", "X-Real-IP", clock);
        Fixture() {
            when(dao.findById(anyInt())).thenAnswer(i -> i.<Integer>getArgument(0) == 7 ? account : user(i.getArgument(0)));
            when(dao.acceptTwoFactor(any())).thenAnswer(i -> { User u = i.getArgument(0); u.setTwoFactorAccepted(true); return u; });
            when(sessions.getSession(req)).thenReturn(session);
            when(session.getUser()).thenReturn(account);
            when(session.isTwoFactorNeeded()).thenReturn(true);
            when(service.verifyCode(any(), eq("valid"))).thenReturn(true);
        }
        Response verify(User u, String code) { return SecurityContext.callAs(u, () -> resource.verifyCode(u.getId(), code, req, resp)); }
    }

    @Test void licenseEndpointReturnsValidTrue() {
        assertEquals(Map.of("valid", true), new Fixture().resource.checkLicense().getData());
    }
    @Test void newSessionCannotResetMfaFailureWindow() {
        Fixture f = new Fixture();
        for (int n=0; n<5; n++) assertEquals(Response.ResponseStatus.ERROR, f.verify(f.account,"bad").getStatus());
        verify(f.session).invalidate();
        assertEquals("form.two.factor.auth.retry.later", f.verify(user(7),"valid").getMessage());
        verify(f.service, times(5)).verifyCode(any(),any());
        verify(f.session, never()).setTwoFactorNeeded(false);
        f.clock.now += 300_000;
        assertEquals(Response.ResponseStatus.OK, f.verify(user(7),"valid").getStatus());
        verify(f.session).setTwoFactorNeeded(false);
    }
    @Test void simultaneousAttemptsRespectAccountLimit() throws Exception {
        Fixture f = new Fixture();
        var start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(12)) {
            var jobs = new ArrayList<Future<Response>>();
            for (int n=0;n<12;n++) jobs.add(workers.submit(() -> { start.await(); return f.verify(user(7),"bad"); }));
            start.countDown();
            for (var job:jobs) assertEquals(Response.ResponseStatus.ERROR, job.get(10,TimeUnit.SECONDS).getStatus());
        }
        verify(f.service,times(5)).verifyCode(any(),any());
    }
    @Test void capacityDoesNotEvictBlockedAccounts() {
        Fixture f = new Fixture();
        for (int id=1;id<=10_000;id++) f.verify(user(id),"bad");
        assertEquals("form.two.factor.auth.retry.later",f.verify(user(10_001),"valid").getMessage());
        verify(f.service,times(10_000)).verifyCode(any(),any());
        f.clock.now += 300_000;
        f.verify(user(10_001),"bad");
        verify(f.service,times(10_001)).verifyCode(any(),any());
    }
    @Test void adminResetSupersedesMfaAcceptanceAndMissingSessionCannotSucceed() {
        Fixture f = new Fixture();
        doReturn(null).when(f.dao).acceptTwoFactor(any());
        assertEquals(Response.ResponseStatus.ERROR, f.verify(f.account,"valid").getStatus());
        verify(f.session,never()).setTwoFactorNeeded(false);
        when(f.sessions.getSession(f.req)).thenReturn(null);
        assertEquals(Response.ResponseStatus.ERROR, f.verify(f.account,"valid").getStatus());
    }
    @Test void nativeSessionCompletesMfaAcrossFreshWrappers() {
        Fixture f = new Fixture();
        HttpSession servletSession = nativeSession(f.account);
        when(f.req.getSession(false)).thenReturn(servletSession);
        var provider = new NativeSessionProvider();
        var resource = new TwoFactorResource(f.dao, f.service, provider);

        Response result = SecurityContext.callAs(f.account,
                () -> resource.verifyCode(7, "valid", f.req, f.resp));

        assertEquals(Response.ResponseStatus.OK, result.getStatus());
        assertFalse(provider.getSession(f.req).isTwoFactorNeeded());
        assertTrue(provider.getSession(f.req).getUser().isTwoFactorAccepted());
        assertFalse(provider.getSession(f.req).getUser().isTwoFactor());
    }
    @Test void nativeSessionInvalidationOrReplacementDuringAcceptanceCannotElevate() {
        for (boolean replacement : new boolean[]{false, true}) {
            Fixture f = new Fixture();
            HttpSession original = nativeSession(f.account);
            HttpSession replaced = replacement ? nativeSession(user(7)) : null;
            var current = new AtomicReference<>(original);
            when(f.req.getSession(false)).thenAnswer(i -> current.get());
            doAnswer(i -> {
                current.set(replaced);
                return user(7);
            }).when(f.dao).acceptTwoFactor(any());
            var provider = new NativeSessionProvider();
            var resource = new TwoFactorResource(f.dao, f.service, provider);

            Response result = SecurityContext.callAs(f.account,
                    () -> resource.verifyCode(7, "valid", f.req, f.resp));

            assertEquals(Response.ResponseStatus.ERROR, result.getStatus());
            assertNotNull(original.getAttribute(AuthFilter.twoFactorNeeded));
            if (replacement) assertTrue(provider.getSession(f.req).isTwoFactorNeeded());
        }
    }
    private static HttpSession nativeSession(User user) {
        HttpSession session = mock(HttpSession.class);
        Map<String, Object> attributes = new HashMap<>();
        attributes.put(AuthFilter.sessionCredentials, user);
        attributes.put(AuthFilter.twoFactorNeeded, "true");
        when(session.getAttribute(anyString())).thenAnswer(i -> attributes.get(i.getArgument(0)));
        doAnswer(i -> { attributes.put(i.getArgument(0), i.getArgument(1)); return null; })
                .when(session).setAttribute(anyString(), any());
        doAnswer(i -> { attributes.remove(i.getArgument(0)); return null; }).when(session).removeAttribute(anyString());
        return session;
    }
    @Test void concurrentQrRequestsReturnWinningEnrollmentAndRejectStaleGeneration() {
        Fixture f = new Fixture();
        f.account.setTwoFactorSecret(null);
        User winner = user(7);
        when(f.dao.initializeTwoFactorSecret(any(),any())).thenReturn(winner);
        when(f.service.generateSecret()).thenReturn("loser");
        when(f.service.protectSecret("loser")).thenReturn("protected-loser");
        when(f.service.unprotectSecret("enrollment")).thenReturn("winner");
        when(f.service.buildOtpAuthUri("test","winner")).thenReturn("winning-uri");
        when(f.service.generateQrPng("winning-uri")).thenReturn(new byte[]{1,2});
        for(int n=0;n<2;n++) {
            var response = SecurityContext.callAs(user(7), () -> f.resource.getQrCode(7));
            assertEquals(200,response.getStatus());
            assertArrayEquals(new byte[]{1,2},(byte[])response.getEntity());
        }
        when(f.dao.initializeTwoFactorSecret(any(),any())).thenReturn(null);
        assertEquals(403,SecurityContext.callAs(user(7), () -> f.resource.getQrCode(7)).getStatus());
        assertEquals(403,SecurityContext.callAs(user(8), () -> f.resource.getQrCode(7)).getStatus());
        f.account.setTwoFactorAccepted(true);
        assertEquals(403,SecurityContext.callAs(user(7), () -> f.resource.getQrCode(7)).getStatus());
        verify(f.dao,never()).updateUserUnsecure(any());
    }
    @Test void simultaneousQrRequestsExportThePersistedWinnerThroughRealDao() throws Exception {
        Fixture f = new Fixture();
        UserMapper mapper = mock(UserMapper.class);
        UnsecureDAO dao = new UnsecureDAO(null, mapper, null, null, null, null, null, null,
                null, null, null, null, null, null, "unused", 2, "unused");
        AtomicReference<String> persisted = new AtomicReference<>();
        AtomicInteger reads = new AtomicInteger();
        AtomicInteger candidates = new AtomicInteger();
        CyclicBarrier snapshots = new CyclicBarrier(2);
        when(mapper.findById(7)).thenAnswer(i -> {
            User snapshot = user(7);
            snapshot.setTwoFactorSecret(persisted.get());
            if (reads.incrementAndGet() <= 2) snapshots.await(10, TimeUnit.SECONDS);
            return snapshot;
        });
        when(mapper.initializeTwoFactorSecret(any(), anyString())).thenAnswer(i ->
                persisted.compareAndSet(null, i.getArgument(1)) ? 1 : 0);
        when(f.service.generateSecret()).thenAnswer(i -> "candidate-" + candidates.incrementAndGet());
        when(f.service.protectSecret(anyString())).thenAnswer(i -> i.getArgument(0));
        when(f.service.unprotectSecret(anyString())).thenAnswer(i -> i.getArgument(0));
        when(f.service.buildOtpAuthUri(eq("test"), anyString())).thenAnswer(i -> i.getArgument(1));
        when(f.service.generateQrPng(anyString())).thenAnswer(i -> i.<String>getArgument(0).getBytes(StandardCharsets.UTF_8));
        var resource = new TwoFactorResource(dao, f.service, f.sessions);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> SecurityContext.callAs(user(7), () -> resource.getQrCode(7)));
            var b = pool.submit(() -> SecurityContext.callAs(user(7), () -> resource.getQrCode(7)));
            for (var result : List.of(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS))) {
                assertEquals(200, result.getStatus());
                assertArrayEquals(persisted.get().getBytes(StandardCharsets.UTF_8), (byte[]) result.getEntity());
            }
        }
        assertEquals(2, candidates.get(), "Both requests must observe the missing enrollment before either writes");
    }
}
