package com.hmdm.rest.resource;

import com.hmdm.persistence.CommonDAO;
import com.hmdm.persistence.UnsecureDAO;
import com.hmdm.persistence.UserDAO;
import com.hmdm.persistence.CustomerDAO;
import com.hmdm.persistence.domain.Customer;
import com.hmdm.persistence.mapper.UserMapper;
import com.hmdm.rest.json.LookupItem;
import com.hmdm.session.IHmdmSession;
import com.hmdm.session.IHmdmSessionProvider;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import com.hmdm.persistence.domain.Settings;
import com.hmdm.persistence.domain.User;
import com.hmdm.persistence.domain.UserRole;
import com.hmdm.rest.json.Response;
import com.hmdm.security.SecurityContext;
import com.hmdm.util.PasswordUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class UserResourceSuperAdminTest {

    @AfterEach
    void cleanup() {
        SecurityContext.release();
    }

    @Test
    void superAdminCanEditAnotherCustomersUserWhilePreservingTwoFactorState() {
        UserDAO userDAO = mock(UserDAO.class);
        UnsecureDAO unsecureDAO = mock(UnsecureDAO.class);
        CommonDAO settingsDAO = mock(CommonDAO.class);

        UserRole superRole = new UserRole();
        superRole.setId(1);
        superRole.setSuperAdmin(true);
        User superAdmin = new User();
        superAdmin.setId(1);
        superAdmin.setCustomerId(1);
        superAdmin.setLogin("super");
        superAdmin.setUserRole(superRole);
        SecurityContext.init(superAdmin);

        UserRole orgRole = new UserRole();
        orgRole.setId(2);
        orgRole.setSuperAdmin(false);

        User storedTarget = new User();
        storedTarget.setId(42);
        storedTarget.setCustomerId(2);
        storedTarget.setLogin("tenant-user");
        storedTarget.setUserRole(orgRole);
        storedTarget.setTwoFactorSecret("PRESERVED-SECRET");
        storedTarget.setTwoFactorAccepted(true);

        when(unsecureDAO.findByLogin("tenant-user")).thenReturn(storedTarget);
        when(unsecureDAO.findById(42)).thenReturn(storedTarget);
        when(userDAO.getUserDetails(42)).thenThrow(new com.hmdm.security.SecurityException("cross-customer", 403) {});
        when(userDAO.isRoleAssignmentAllowed(any(User.class))).thenReturn(true);
        when(settingsDAO.getSettings()).thenReturn(new Settings());

        UserResource resource = new UserResource(userDAO, settingsDAO, unsecureDAO, null);

        User incoming = new User();
        incoming.setId(42);
        incoming.setCustomerId(2);
        incoming.setLogin("tenant-user");
        incoming.setName("Updated Name");
        incoming.setUserRole(orgRole);

        Response resp = resource.updateUser(incoming);
        assertEquals(Response.ResponseStatus.OK, resp.getStatus());

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(userDAO).updateUserMainDetails(saved.capture());
        assertEquals("PRESERVED-SECRET", saved.getValue().getTwoFactorSecret());
        assertTrue(saved.getValue().isTwoFactorAccepted());
    }

    @Test
    void daoSecurityExceptionReturnsPermissionDenied() {
        UserDAO userDAO = mock(UserDAO.class);
        UnsecureDAO unsecureDAO = mock(UnsecureDAO.class);
        CommonDAO settingsDAO = mock(CommonDAO.class);

        UserRole adminRole = new UserRole();
        adminRole.setId(2);
        adminRole.setSuperAdmin(false);
        User orgAdmin = new User();
        orgAdmin.setId(10);
        orgAdmin.setCustomerId(1);
        orgAdmin.setLogin("admin");
        orgAdmin.setUserRole(adminRole);
        SecurityContext.init(orgAdmin);

        when(userDAO.isOrgAdmin(orgAdmin)).thenReturn(true);
        when(userDAO.isRoleAssignmentAllowed(any(User.class))).thenReturn(true);
        when(settingsDAO.getSettings()).thenReturn(new Settings());
        doThrow(com.hmdm.security.SecurityException.onCustomerDataAccessViolation(99, "group"))
                .when(userDAO).insert(any(User.class));

        UserResource resource = new UserResource(userDAO, settingsDAO, unsecureDAO, null);
        User incoming = new User();
        incoming.setLogin("new-user");
        incoming.setNewPassword("secret");
        incoming.setUserRole(adminRole);

        Response resp = resource.updateUser(incoming);
        assertEquals(Response.ResponseStatus.ERROR, resp.getStatus());
        assertEquals("error.permission.denied", resp.getMessage());
    }

    @Test
    void superAdminCanGetAndUpdateAnotherCustomersUserDetails() {
        UserDAO userDAO = mock(UserDAO.class);
        UnsecureDAO unsecureDAO = mock(UnsecureDAO.class);
        CommonDAO settingsDAO = mock(CommonDAO.class);

        UserRole superRole = new UserRole();
        superRole.setId(1);
        superRole.setSuperAdmin(true);
        User superAdmin = new User();
        superAdmin.setId(1);
        superAdmin.setCustomerId(1);
        superAdmin.setLogin("super");
        superAdmin.setUserRole(superRole);
        SecurityContext.init(superAdmin);

        UserRole orgRole = new UserRole();
        orgRole.setId(2);
        orgRole.setSuperAdmin(false);

        User storedTarget = new User();
        storedTarget.setId(42);
        storedTarget.setCustomerId(2);
        storedTarget.setLogin("tenant-user");
        storedTarget.setName("Old Name");
        storedTarget.setEmail("old@example.com");
        storedTarget.setUserRole(orgRole);

        when(unsecureDAO.findById(42)).thenReturn(storedTarget);
        when(userDAO.getUserDetails(42)).thenThrow(new com.hmdm.security.SecurityException("cross-customer", 403) {});
        when(userDAO.isRoleAssignmentAllowed(any(User.class))).thenReturn(true);

        UserResource resource = new UserResource(userDAO, settingsDAO, unsecureDAO, null);

        Response detailsResp = resource.getUserDetails(42);
        assertEquals(Response.ResponseStatus.OK, detailsResp.getStatus());

        User patch = new User();
        patch.setId(42);
        patch.setName("New Name");
        patch.setEmail("old@example.com");
        Response updateResp = resource.updateUserDetails(patch);
        assertEquals(Response.ResponseStatus.OK, updateResp.getStatus());
        // The contact endpoint must not use the general security/access writer.
        verify(userDAO, never()).updateUserMainDetails(any());
        assertEquals("New Name", ((User) updateResp.getData()).getName());
    }

    @Test
    void profilePatchPreservesConcurrentSecurityChanges() {
        User admin = account(1, 1, true);
        SecurityContext.init(admin);
        User snapshot = account(42, 2, false);
        snapshot.setGroups(List.of(new LookupItem(10, "old-access")));
        snapshot.setConfigurations(List.of(new LookupItem(20, "old-access")));
        snapshot.setTwoFactorSecret("old-enrollment");
        snapshot.setTwoFactorAccepted(true);
        User stored = account(42, 2, false);
        stored.getUserRole().setId(3);
        stored.setAllDevicesAvailable(false);
        stored.setAllConfigAvailable(false);
        stored.setGroups(List.of());
        stored.setConfigurations(List.of());
        stored.setPasswordReset(true);
        UserMapper mapper = mock(UserMapper.class, invocation -> {
            switch (invocation.getMethod().getName()) {
                case "findById": return stored;
                case "updateContactDetails": {
                    User patch = invocation.getArgument(0);
                    stored.setName(patch.getName());
                    stored.setEmail(patch.getEmail());
                    return 1;
                }
                case "updateUserMainDetails": {
                    User patch = invocation.getArgument(0);
                    stored.setUserRole(patch.getUserRole());
                    stored.setAllDevicesAvailable(patch.isAllDevicesAvailable());
                    stored.setAllConfigAvailable(patch.isAllConfigAvailable());
                    stored.setPasswordReset(patch.isPasswordReset());
                    stored.setTwoFactorSecret(patch.getTwoFactorSecret());
                    stored.setTwoFactorAccepted(patch.isTwoFactorAccepted());
                    break;
                }
            }
            return RETURNS_DEFAULTS.answer(invocation);
        });
        UnsecureDAO unsecure = mock(UnsecureDAO.class);
        when(unsecure.findById(42)).thenReturn(snapshot);
        UserResource resource = new UserResource(new UserDAO(mapper, 2), null, unsecure, null);
        User patch = new User();
        patch.setId(42);
        patch.setName("New Contact");
        patch.setEmail("new@example.test");
        Response response = resource.updateUserDetails(patch);
        assertEquals(Response.ResponseStatus.OK, response.getStatus());
        assertEquals("New Contact", stored.getName());
        assertEquals("new@example.test", stored.getEmail());
        assertEquals(3, stored.getUserRole().getId());
        assertFalse(stored.isAllDevicesAvailable());
        assertFalse(stored.isAllConfigAvailable());
        assertTrue(stored.isPasswordReset());
        assertNull(stored.getTwoFactorSecret());
        assertFalse(stored.isTwoFactorAccepted());
        assertTrue(stored.getGroups().isEmpty());
        assertTrue(stored.getConfigurations().isEmpty());
        verify(mapper, never()).removeDeviceGroupsAccessByUserId(anyInt(), anyInt());
        verify(mapper, never()).removeConfigurationAccessByUserId(anyInt(), anyInt());
    }

    @Test
    void tokenlessUserImpersonationPreparesBeforeInvalidation() throws Exception {
        impersonation(false, false);
    }

    @Test
    void staleUserImpersonationLeavesAdministratorSessionIntact() throws Exception {
        impersonation(false, true);
    }

    @Test
    void tokenlessCustomerImpersonationPreparesBeforeInvalidation() throws Exception {
        impersonation(true, false);
    }

    @Test
    void staleCustomerImpersonationLeavesAdministratorSessionIntact() throws Exception {
        impersonation(true, true);
    }

    private void impersonation(boolean customer, boolean stale) throws Exception {
        User admin = account(1, 1, true);
        SecurityContext.init(admin);
        User lite = account(42, 2, false);
        User full = account(42, 2, false);
        full.setPassword("stored-password");
        AtomicReference<User> identity = new AtomicReference<>(admin);
        UnsecureDAO unsecure = mock(UnsecureDAO.class, invocation -> switch (invocation.getMethod().getName()) {
            case "findById" -> lite;
            case "findFullById", "findByLoginOrEmail" -> full;
            case "ensureAuthToken" -> {
                assertSame(admin, identity.get(), "Preparation must precede session invalidation");
                assertEquals("stored-password", ((User) invocation.getArgument(0)).getPassword());
                if (stale) yield null;
                User prepared = account(42, 2, false);
                prepared.setAuthToken("winning-token");
                prepared.setPasswordReset(true);
                prepared.setPasswordResetToken("forced-reset");
                yield prepared;
            }
            case "setUserNewPasswordUnsecure" -> throw new AssertionError("Impersonation must not write passwords");
            default -> RETURNS_DEFAULTS.answer(invocation);
        });
        UserDAO users = mock(UserDAO.class);
        when(users.findOrgAdmin(2)).thenReturn(lite);
        IHmdmSessionProvider sessions = mock(IHmdmSessionProvider.class);
        IHmdmSession old = mock(IHmdmSession.class);
        IHmdmSession next = mock(IHmdmSession.class);
        when(sessions.getSession(any())).thenReturn(old);
        doAnswer(inv -> { identity.set(null); return null; }).when(old).invalidate();
        when(sessions.getOrCreateSession(any(), any(), eq(true))).thenReturn(next);
        doAnswer(inv -> { identity.set(inv.getArgument(0)); return null; }).when(next).setUser(any());
        HttpServletRequest req = mock(HttpServletRequest.class);
        HttpServletResponse resp = mock(HttpServletResponse.class);
        Response response;
        if (customer) {
            CustomerDAO customers = mock(CustomerDAO.class);
            Customer target = new Customer();
            target.setId(2);
            when(customers.findById(2)).thenReturn(target);
            response = new CustomerResource(customers, unsecure, users, null, sessions, null, null, "unused")
                    .impersonateCustomer(2, req, resp);
        } else {
            response = new UserResource(users, null, unsecure, sessions).login(42, req, resp);
        }
        if (stale) {
            assertEquals(Response.ResponseStatus.ERROR, response.getStatus());
            assertSame(admin, identity.get());
            verify(old, never()).invalidate();
            verify(next, never()).setUser(any());
        } else {
            assertEquals(Response.ResponseStatus.OK, response.getStatus());
            assertEquals(42, identity.get().getId());
            assertEquals("winning-token", identity.get().getAuthToken());
            assertTrue(identity.get().isPasswordReset());
            assertEquals("forced-reset", identity.get().getPasswordResetToken());
            assertNull(identity.get().getPassword());
        }
    }

    private static User account(int id, int customer, boolean superAdmin) {
        UserRole role = new UserRole();
        role.setId(superAdmin ? 1 : 2);
        role.setSuperAdmin(superAdmin);
        User user = new User();
        user.setId(id);
        user.setCustomerId(customer);
        user.setUserRole(role);
        return user;
    }

    @Test
    void selfServicePasswordChangeCannotUndoAnAdministratorReset() {
        User snapshot = account(42, 2, false);
        snapshot.setLogin("fixture");
        snapshot.setPassword(PasswordUtil.getHashFromMd5("old-md5"));
        snapshot.setAuthToken("original-generation");
        snapshot.setTwoFactorSecret("original-enrollment");
        snapshot.setTwoFactorAccepted(true);
        User reset = account(42, 2, false);
        reset.setPassword("administrator-password");
        reset.setAuthToken("administrator-generation");
        reset.setPasswordReset(true);
        reset.setPasswordResetToken("administrator-link");
        AtomicReference<User> stored = new AtomicReference<>(reset);
        UserMapper mapper = mock(UserMapper.class, call -> switch (call.getMethod().getName()) {
            case "findByLogin" -> snapshot;
            case "findById" -> stored.get();
            case "updatePassword" -> { stored.set(call.getArgument(0)); yield null; }
            case "changeOwnPassword" -> 0;
            default -> RETURNS_DEFAULTS.answer(call);
        });
        SecurityContext.init(snapshot);
        User input = account(42, 2, false);
        input.setOldPassword("old-md5");
        input.setNewPassword("new-md5");

        Response result = new UserResource(new UserDAO(mapper, 2), null, null, null).updatePassword(input);

        assertEquals(Response.ResponseStatus.ERROR, result.getStatus());
        assertSame(reset, stored.get());
        assertTrue(stored.get().isPasswordReset());
        assertEquals("administrator-generation", stored.get().getAuthToken());
        assertFalse(stored.get().isTwoFactorAccepted());
        assertNull(stored.get().getTwoFactorSecret());
    }
}
