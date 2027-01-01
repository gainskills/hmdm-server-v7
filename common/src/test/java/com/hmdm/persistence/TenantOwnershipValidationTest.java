package com.hmdm.persistence;

import com.google.inject.Injector;
import com.hmdm.event.EventService;
import com.hmdm.persistence.domain.*;
import com.hmdm.persistence.mapper.*;
import com.hmdm.rest.json.ApplicationConfigurationLink;
import com.hmdm.rest.json.FileConfigurationLink;
import com.hmdm.rest.json.LinkConfigurationsToAppRequest;
import com.hmdm.rest.json.LookupItem;
import com.hmdm.security.SecurityContext;
import com.hmdm.security.SecurityException;
import com.hmdm.util.APKFileAnalyzer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class TenantOwnershipValidationTest {

    private User tenantUser;

    @BeforeEach
    void initContext() {
        UserRole role = new UserRole();
        role.setId(2);
        role.setSuperAdmin(false);
        tenantUser = new User();
        tenantUser.setId(7);
        tenantUser.setLogin("tenant-admin");
        tenantUser.setCustomerId(10);
        tenantUser.setAllDevicesAvailable(true);
        tenantUser.setAllConfigAvailable(true);
        tenantUser.setUserRole(role);
        SecurityContext.init(tenantUser);
    }

    @AfterEach
    void releaseContext() {
        SecurityContext.release();
    }

    @Test
    void configurationDaoRejectsForeignFileAndAppIdsBeforeMutation() {
        ConfigurationMapper mapper = mock(ConfigurationMapper.class);
        ApplicationMapper appMapper = mock(ApplicationMapper.class);
        ConfigurationDAO dao = new ConfigurationDAO(mapper, appMapper, null, null, "https://mdm.example", mock(EventService.class));

        Configuration cfg = new Configuration();
        cfg.setName("cfg");
        ConfigurationFile foreignFile = new ConfigurationFile();
        foreignFile.setFileId(999);
        cfg.setFiles(List.of(foreignFile));
        when(mapper.countOwnedFiles(eq(10), any())).thenReturn(0);

        assertThrows(SecurityException.class, () -> dao.insertConfiguration(cfg));
        verify(mapper, never()).insertConfiguration(any());

        Configuration cfgWithForeignMainApp = new Configuration();
        cfgWithForeignMainApp.setName("cfg2");
        cfgWithForeignMainApp.setMainAppId(888);
        when(mapper.accessibleVersionOwners(eq(10), any())).thenReturn(List.of());

        assertThrows(SecurityException.class, () -> dao.insertConfiguration(cfgWithForeignMainApp));
        verify(mapper, never()).insertConfiguration(any());
    }

    @Test
    void accessibleVersionMustBelongToSubmittedApplication() {
        ConfigurationMapper mapper = mock(ConfigurationMapper.class);
        ConfigurationDAO dao = new ConfigurationDAO(mapper, null, null, null, "", null);
        Application app = new Application();
        app.setId(20);
        app.setUsedVersionId(42);
        Configuration cfg = new Configuration();
        cfg.setApplications(List.of(app));
        when(mapper.countAccessibleApplications(eq(10), any())).thenReturn(1);
        when(mapper.accessibleVersionOwners(eq(10), any())).thenReturn(List.of(new ConfigurationMapper.VersionOwner(42, 21)));
        assertThrows(SecurityException.class, () -> dao.insertConfiguration(cfg));
        verify(mapper, never()).insertConfiguration(any());
        app.setId(21);
        cfg.setMainAppId(42);
        dao.insertConfiguration(cfg);
        verify(mapper).insertConfiguration(cfg);
    }

    @Test
    void iconDaoRejectsForeignFileOnInsertAndUpdate() {
        IconMapper mapper = mock(IconMapper.class);
        IconDAO dao = new IconDAO(mapper);
        when(mapper.countOwnedFile(10, 500)).thenReturn(0);

        Icon icon = new Icon();
        icon.setName("stolen");
        icon.setFileId(500);
        assertThrows(SecurityException.class, () -> dao.insertIcon(icon));
        verify(mapper, never()).insertIcon(any());

        Icon stored = new Icon();
        stored.setId(1);
        stored.setCustomerId(10);
        when(mapper.getById(1)).thenReturn(stored);
        icon.setId(1);
        icon.setCustomerId(10);
        assertThrows(SecurityException.class, () -> dao.updateIcon(icon));
        verify(mapper, never()).updateIcon(any());
    }

    @Test
    void userDaoValidatesGroupsAndPersistsConfigurationAccessOnInsert() {
        UserMapper mapper = mock(UserMapper.class);
        UserDAO dao = new UserDAO(mapper, 2);

        User newUser = new User();
        newUser.setCustomerId(10);
        newUser.setAllDevicesAvailable(false);
        newUser.setAllConfigAvailable(false);
        newUser.setGroups(List.of(new LookupItem(1, "g1")));
        newUser.setConfigurations(List.of(new LookupItem(2, "c1")));

        when(mapper.countOwnedGroups(eq(10), any())).thenReturn(1);
        when(mapper.countOwnedConfigurations(eq(10), any())).thenReturn(0);
        assertThrows(SecurityException.class, () -> dao.insert(newUser));
        verify(mapper, never()).insert(any());

        when(mapper.countOwnedConfigurations(eq(10), any())).thenReturn(1);
        doAnswer(inv -> {
            inv.getArgument(0, User.class).setId(55);
            return 1;
        }).when(mapper).insert(any(User.class));

        dao.insert(newUser);
        verify(mapper).insertUserDeviceGroupsAccess(55, List.of(1));
        verify(mapper).insertUserConfigurationAccess(55, List.of(2));
    }

    @Test
    void contactUpdateRejectsForeignTenantEvenWithForgedCustomerId() {
        UserMapper mapper = mock(UserMapper.class);
        User stored = new User();
        stored.setId(42);
        stored.setCustomerId(20);
        when(mapper.findById(42)).thenReturn(stored);
        User patch = new User();
        patch.setId(42);
        patch.setCustomerId(10);
        assertThrows(SecurityException.class, () -> new UserDAO(mapper, 2).updateContactDetails(patch));
        verify(mapper, never()).updateContactDetails(any());
    }

    @Test
    void contactUpdateAllowsSuperAdminAcrossCustomersButRejectsZeroRows() {
        tenantUser.getUserRole().setSuperAdmin(true);
        UserMapper mapper = mock(UserMapper.class);
        User stored = new User();
        stored.setId(42);
        stored.setCustomerId(20);
        when(mapper.findById(42)).thenReturn(stored);
        User patch = new User();
        patch.setId(42);
        patch.setCustomerId(20);
        patch.setName("Contact");
        when(mapper.updateContactDetails(patch)).thenAnswer(inv -> {
            stored.setName(inv.getArgument(0, User.class).getName());
            return 1;
        });
        UserDAO dao = new UserDAO(mapper, 2);
        dao.updateContactDetails(patch);
        assertEquals("Contact", stored.getName());
        when(mapper.updateContactDetails(patch)).thenReturn(0);
        assertThrows(SecurityException.class, () -> dao.updateContactDetails(patch));
    }

    @Test
    void deviceDaoSaveApplicationSettingsRejectsForeignApplication() {
        DeviceMapper mapper = mock(DeviceMapper.class);
        DeviceDAO dao = new DeviceDAO(mapper, null, null, mock(Injector.class), mock(EventService.class), 4);
        Device device = new Device();
        device.setId(5);
        device.setCustomerId(10);
        when(mapper.getDeviceById(5)).thenReturn(device);
        when(mapper.countAccessibleApplications(eq(10), any())).thenReturn(0);

        ApplicationSetting setting = new ApplicationSetting();
        setting.setApplicationId(777);
        assertThrows(SecurityException.class, () -> dao.saveDeviceApplicationSettings(5, List.of(setting)));
        verify(mapper, never()).deleteDeviceApplicationSettings(any());
        verify(mapper, never()).insertDeviceApplicationSettings(any(), any());
    }

    @Test
    void uploadedFileDaoUpdateFileConfigurationsRejectsForeignTarget() {
        UploadedFileMapper fileMapper = mock(UploadedFileMapper.class);
        ConfigurationFileMapper cfMapper = mock(ConfigurationFileMapper.class);
        UploadedFileDAO dao = new UploadedFileDAO(fileMapper, cfMapper, mock(CustomerDAO.class), "/tmp");

        FileConfigurationLink link = new FileConfigurationLink();
        link.setFileId(100);
        link.setConfigurationId(200);
        link.setUpload(true);
        when(cfMapper.countAccessibleConfigurations(eq(10), eq(7), any())).thenReturn(0);

        assertThrows(SecurityException.class, () -> dao.updateFileConfigurations(List.of(link)));
        verify(cfMapper, never()).insertConfigurationFile(any());
    }

    @Test
    void applicationDaoUpdateApplicationConfigurationsRejectsForeignConfig() {
        ApplicationMapper appMapper = mock(ApplicationMapper.class);
        ApplicationDAO dao = new ApplicationDAO(appMapper, mock(CustomerDAO.class), "/tmp", "http://base", "http://trusted", mock(APKFileAnalyzer.class), mock(EventService.class));

        ApplicationConfigurationLink link = new ApplicationConfigurationLink();
        link.setApplicationId(3);
        link.setConfigurationId(999);
        link.setAction(1);
        LinkConfigurationsToAppRequest req = new LinkConfigurationsToAppRequest();
        req.setApplicationId(3);
        req.setConfigurations(List.of(link));

        when(appMapper.countAccessibleApplications(eq(10), any())).thenReturn(1);
        when(appMapper.countAccessibleConfigurations(eq(10), eq(7), any())).thenReturn(0);

        assertThrows(SecurityException.class, () -> dao.updateApplicationConfigurations(req));
        verify(appMapper, never()).deleteApplicationConfigurationLinksForSamePkg(anyInt(), anyInt());
    }

    @Test
    void unsecureDaoUserHasDeviceAccessHonorsBooleanFalse() {
        UserMapper userMapper = mock(UserMapper.class);
        UnsecureDAO dao = new UnsecureDAO(
                mock(DeviceMapper.class),
                userMapper,
                mock(ConfigurationMapper.class),
                mock(CommonMapper.class),
                mock(ApplicationMapper.class),
                mock(UploadedFileMapper.class),
                mock(ApplicationDAO.class),
                mock(ApplicationSettingDAO.class),
                mock(UserDAO.class),
                mock(CommonDAO.class),
                mock(CustomerDAO.class),
                mock(ConfigurationFileMapper.class),
                mock(CustomerMapper.class),
                mock(EventService.class),
                "/tmp",
                2,
                "com.hmdm.launcher"
        );
        when(userMapper.hasDeviceAccess(7, 100)).thenReturn(Boolean.FALSE);
        when(userMapper.hasDeviceAccess(7, 101)).thenReturn(Boolean.TRUE);
        when(userMapper.hasDeviceAccess(7, 102)).thenReturn(null);

        assertFalse(dao.userHasDeviceAccess(7, 100));
        assertTrue(dao.userHasDeviceAccess(7, 101));
        assertFalse(dao.userHasDeviceAccess(7, 102));
    }

    @Test
    void userRoleDaoDeleteRejectsSuperAdminRole() {
        UnsecureDAO unsecureDAO = mock(UnsecureDAO.class);
        UserDAO userDAO = mock(UserDAO.class);
        UserRoleMapper roleMapper = mock(UserRoleMapper.class);
        when(unsecureDAO.isSingleCustomer()).thenReturn(true);
        when(userDAO.isOrgAdmin(any())).thenReturn(true);

        UserRole superRole = new UserRole();
        superRole.setId(1);
        superRole.setSuperAdmin(true);
        when(roleMapper.findById(1)).thenReturn(superRole);

        UserRoleDAO roleDAO = new UserRoleDAO(unsecureDAO, userDAO, roleMapper, 2);
        assertThrows(SecurityException.class, () -> roleDAO.delete(1));
        verify(roleMapper, never()).delete(1);
    }

    @Test
    void authFilterRejectsTwoFactorSubstringBypass() throws Exception {
        SecurityContext.release();
        com.hmdm.session.IHmdmSessionProvider sessionProvider = mock(com.hmdm.session.IHmdmSessionProvider.class);
        com.hmdm.session.IHmdmSession session = mock(com.hmdm.session.IHmdmSession.class);
        UserDAO userDAO = mock(UserDAO.class);

        User user = new User();
        user.setId(7);
        user.setCustomerId(10);
        user.setAuthToken("tok");
        when(session.getUser()).thenReturn(user);
        when(session.isTwoFactorNeeded()).thenReturn(true);

        jakarta.servlet.http.HttpServletRequest req = mock(jakarta.servlet.http.HttpServletRequest.class);
        jakarta.servlet.http.HttpServletResponse resp = mock(jakarta.servlet.http.HttpServletResponse.class);
        jakarta.servlet.FilterChain chain = mock(jakarta.servlet.FilterChain.class);
        when(sessionProvider.getSession(req)).thenReturn(session);
        when(req.getServletPath()).thenReturn("/rest/private/devices/number/rest/private/plugin-twofactor");

        com.hmdm.rest.filter.AuthFilter filter = new com.hmdm.rest.filter.AuthFilter(userDAO, sessionProvider);
        filter.doFilter(req, resp, chain);

        verify(resp).sendError(403);
        verify(chain, never()).doFilter(any(), any());
    }
}
