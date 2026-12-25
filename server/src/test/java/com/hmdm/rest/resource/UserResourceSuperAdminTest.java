package com.hmdm.rest.resource;

import com.hmdm.persistence.CommonDAO;
import com.hmdm.persistence.UnsecureDAO;
import com.hmdm.persistence.UserDAO;
import com.hmdm.persistence.domain.Settings;
import com.hmdm.persistence.domain.User;
import com.hmdm.persistence.domain.UserRole;
import com.hmdm.rest.json.Response;
import com.hmdm.security.SecurityContext;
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
        verify(userDAO).updateUserMainDetails(storedTarget);
    }
}
