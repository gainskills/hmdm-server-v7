package com.hmdm.rest.resource;

import com.hmdm.persistence.*;
import com.hmdm.persistence.domain.*;
import com.hmdm.persistence.mapper.PendingSignupMapper;
import com.hmdm.rest.json.*;
import com.hmdm.service.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SignupResourceTest {
    static class Fixture {
        final UnsecureDAO dao = mock(UnsecureDAO.class);
        final EmailService mail = mock(EmailService.class);
        final AtomicReference<PendingSignup> pending = new AtomicReference<>();
        final List<Customer> created = new CopyOnWriteArrayList<>();
        final PendingSignupMapper mapper = mock(PendingSignupMapper.class, invocation -> {
            String method = invocation.getMethod().getName();
            if (method.equals("insert")) { pending.set(invocation.getArgument(0)); return null; }
            if (method.equals("getByToken")) return pending.get();
            if (method.equals("getByEmail")) return null;
            if (method.equals("remove")) {
                PendingSignup p = pending.get();
                if(p != null && p.getEmail().equals(invocation.getArgument(0))) pending.compareAndSet(p,null);
                return null;
            }
            if (method.equals("consume")) {
                PendingSignup p = pending.get();
                return p != null && p.getToken().equals(invocation.getArgument(0))
                        && p.getSignupTime() > invocation.<Long>getArgument(1)
                        && pending.compareAndSet(p,null) ? p : null;
            }
            return RETURNS_DEFAULTS.answer(invocation);
        });
        final SignupResource resource = new SignupResource(mock(CommonDAO.class),dao,new PendingSignupDAO(mapper),
                mail,mock(MailchimpService.class),"admin@example.test","https://example.test/mdm",true,false,"","","3","100","365","1");
        Fixture() {
            when(mail.isConfigured()).thenReturn(true);
            doAnswer(i -> { created.add(i.getArgument(0)); return null; }).when(dao).signupCustomerUnsecure(any(),any(),anyBoolean());
            PendingSignup p = new PendingSignup(); p.setEmail(" User@Example.Test "); p.setLanguage("en");
            p.setToken("link"); p.setSignupTime(System.currentTimeMillis()); pending.set(p);
        }
        SignupCompleteRequest request(String name) {
            var r = new SignupCompleteRequest(); r.setName(name); r.setToken("link");
            r.setFirstName("First"); r.setLastName("Last"); r.setPasswd("synthetic"); return r;
        }
    }
    @Test void whitespaceEmailCannotReuseVerificationToken() {
        Fixture f = new Fixture();
        assertEquals(Response.ResponseStatus.OK,f.resource.complete(f.request("one")).getStatus());
        assertEquals(Response.ResponseStatus.ERROR,f.resource.complete(f.request("two")).getStatus());
        assertEquals(1,f.created.size()); assertEquals("user@example.test",f.created.getFirst().getEmail());
        verify(f.dao).getCustomerByEmailUnsecure("user@example.test");
        verify(f.dao).findByEmail("user@example.test");
    }
    @Test void verificationNormalizesBeforeStorageAndLookups() {
        Fixture f = new Fixture(); PendingSignup input = f.pending.get(); f.pending.set(null);
        assertEquals(Response.ResponseStatus.OK,f.resource.verifyEmail(input).getStatus());
        assertEquals("user@example.test",f.pending.get().getEmail());
        verify(f.dao).getCustomerByEmailUnsecure("user@example.test");
        verify(f.dao).findByEmail("user@example.test");
    }
    @Test void simultaneousCompletionsClaimOneToken() throws Exception {
        Fixture f = new Fixture(); var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> { start.await(); return f.resource.complete(f.request("one")); });
            var b = pool.submit(() -> { start.await(); return f.resource.complete(f.request("two")); });
            start.countDown();
            var results=List.of(a.get(10,TimeUnit.SECONDS).getStatus(),b.get(10,TimeUnit.SECONDS).getStatus());
            assertEquals(1,results.stream().filter(s -> s==Response.ResponseStatus.OK).count());
        }
        assertEquals(1,f.created.size());
    }
    @Test void failureAfterClaimCannotReplayCreation() {
        Fixture f = new Fixture(); AtomicInteger calls = new AtomicInteger();
        doAnswer(i -> { calls.incrementAndGet(); throw new IllegalStateException("synthetic creation failure"); })
                .when(f.dao).signupCustomerUnsecure(any(),any(),anyBoolean());
        assertEquals(Response.ResponseStatus.ERROR,f.resource.complete(f.request("one")).getStatus());
        assertNull(f.pending.get());
        assertEquals(Response.ResponseStatus.ERROR,f.resource.complete(f.request("two")).getStatus());
        assertEquals(1,calls.get());
        verify(f.mail,never()).sendEmail(any(),any(),any());
    }
    @Test void expiredClaimOrNewEmailOwnerDoesNotCreateCustomer() {
        Fixture f = new Fixture(); f.pending.get().setSignupTime(1L);
        assertEquals(Response.ResponseStatus.ERROR,f.resource.complete(f.request("one")).getStatus());
        f.pending.get().setSignupTime(System.currentTimeMillis());
        when(f.dao.findByEmail("user@example.test")).thenReturn(new User());
        assertEquals(Response.ResponseStatus.ERROR,f.resource.complete(f.request("two")).getStatus());
        assertTrue(f.created.isEmpty());
    }
}
