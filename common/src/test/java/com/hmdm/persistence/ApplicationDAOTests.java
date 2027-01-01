/*
 * Headwind MDM: Open Source Android MDM Software https://h-mdm.com
 *
 * Copyright (C) 2019 Headwind Solutions LLC (https://h-mdm.com)
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except in compliance with the License. You may obtain a
 * copy of the License at http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License is distributed on an "AS IS" BASIS, WITHOUT
 * WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the License for the specific language governing permissions and limitations
 * under the License.
 */

package com.hmdm.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.io.TempDir;
import com.hmdm.event.EventService;
import com.hmdm.persistence.domain.Application;
import com.hmdm.persistence.domain.ApplicationVersion;
import com.hmdm.persistence.domain.Customer;
import com.hmdm.persistence.domain.User;
import com.hmdm.persistence.mapper.ApplicationMapper;
import com.hmdm.rest.json.APKFileDetails;
import com.hmdm.security.SecurityContext;
import com.hmdm.util.APKFileAnalyzer;
import com.hmdm.util.FileUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mockito;

/**
 * Tests for {@link ApplicationDAO#removeApplicationVersionById(Integer)} and {@link ApplicationDAO#removeApplicationVersionByIdWithAPKFile(Integer)}:
 * Tests covering the main/content app rebind fix (remap and delete, the refusal branches, and the latest-version recalculation) and the
 * shared-APK-file guard.
 */
public class ApplicationDAOTests {

    private static final Integer APP_ID = 7;
    private static final Integer VERSION_ID = 100;
    private static final Integer REPLACEMENT_ID = 101;
    private static final Integer CUSTOMER_ID = 42;
    private static final String URL = "http://example.com/old.apk";

    private ApplicationMapper mapper;
    private CustomerDAO customerDAO;
    private APKFileAnalyzer apkFileAnalyzer;
    private EventService eventService;
    private ApplicationDAO dao;

    @BeforeEach
    public void setUp() {
        SecurityContext.init(stubUser());
        mapper = mock(ApplicationMapper.class);
        customerDAO = mock(CustomerDAO.class);
        apkFileAnalyzer = mock(APKFileAnalyzer.class);
        eventService = mock(EventService.class);
        dao = new ApplicationDAO(mapper, customerDAO, "/tmp", "http://test", "http://trusted", apkFileAnalyzer, eventService);
    }

    @AfterEach
    public void tearDown() {
        // removeApplicationVersionByIdWithAPKFile reads the thread-local SecurityContext; clear it
        // so it never leaks into another test.
        SecurityContext.release();
    }

    private ApplicationVersion stubVersion() {
        ApplicationVersion v = new ApplicationVersion();
        v.setId(VERSION_ID);
        v.setApplicationId(APP_ID);
        v.setDeletionProhibited(false);
        v.setCommonApplication(false);
        v.setUrl(URL);
        return v;
    }

    private Application stubApp() {
        Application a = new Application();
        a.setId(APP_ID);
        a.setCustomerId(CUSTOMER_ID);
        // latestVersion intentionally != VERSION_ID so the recalc/auto-update branch
        // at ApplicationDAO line ~865 is not exercised.
        a.setLatestVersion(REPLACEMENT_ID);
        return a;
    }

    private User stubUser() {
        User u = new User();
        u.setUserRole(new com.hmdm.persistence.domain.UserRole());
        u.setCustomerId(CUSTOMER_ID);
        return u;
    }

    private Path prepareApkReplacement(Path root) throws Exception {
        dao = new ApplicationDAO(mapper, customerDAO, root.toString(), "http://test", "http://trusted", apkFileAnalyzer, eventService);
        var app = stubApp();
        app.setPkg("launcher");
        when(mapper.findById(APP_ID)).thenReturn(app);
        var customer = new Customer();
        customer.setFilesDir("tenant");
        when(customerDAO.findById(CUSTOMER_ID)).thenReturn(customer);
        var details = new APKFileDetails();
        details.setPkg("launcher");
        details.setVersion("1.0");
        when(apkFileAnalyzer.analyzeFile(any())).thenReturn(details);
        when(mapper.getDuplicateVersionForApp(APP_ID, -1, "1.0")).thenReturn(VERSION_ID);
        when(mapper.findVersionById(VERSION_ID)).thenReturn(stubVersion());
        Path dir = Files.createDirectory(root.resolve("tenant"));
        return Files.writeString(dir.resolve("launcher.apk"), "original");
    }

    @Test
    void failedUploadCannotRollBackConcurrentReplacement(@TempDir Path root) throws Exception {
        Path apk = prepareApkReplacement(root);
        Path first = FileUtil.createTempFile("launcher.apk").toPath();
        Path second = FileUtil.createTempFile("launcher.apk").toPath();
        try (var executor = Executors.newSingleThreadExecutor()) {
            var failing = new ApplicationVersion();
            failing.setApplicationId(APP_ID);
            failing.setFilePath(Files.writeString(first, "failed").toString());
            var succeeding = new ApplicationVersion();
            succeeding.setApplicationId(APP_ID);
            succeeding.setFilePath(Files.writeString(second, "committed").toString());
            var firstUpdating = new CountDownLatch(1);
            var secondCommitted = new CountDownLatch(1);
            Mockito.doAnswer(call -> {
                if (call.getArgument(0) == failing) {
                    firstUpdating.countDown();
                    // Without serialization the second upload finishes before this rollback.
                    secondCommitted.await(1, TimeUnit.SECONDS);
                    throw new DAOException("update failed");
                }
                return null;
            }).when(mapper).updateApplicationVersion(any());
            var rollback = executor.submit(() -> SecurityContext.callAs(stubUser(), () ->
                    assertThrows(DAOException.class, () -> dao.insertApplicationVersion(failing))));
            assertTrue(firstUpdating.await(5, TimeUnit.SECONDS));
            assertEquals(VERSION_ID, dao.insertApplicationVersion(succeeding));
            secondCommitted.countDown();
            rollback.get(5, TimeUnit.SECONDS);
            assertEquals("committed", Files.readString(apk));
        } finally {
            Files.deleteIfExists(first);
            Files.deleteIfExists(second);
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void apkReplacementKeepsOnlyTheCommittedContent(boolean failUpdate, @TempDir Path root) throws Exception {
        Path apk = prepareApkReplacement(root);
        Path upload = FileUtil.createTempFile("launcher.apk").toPath();
        try {
            Files.writeString(upload, "replacement");
            var version = new ApplicationVersion();
            version.setApplicationId(APP_ID);
            version.setFilePath(upload.toString());
            if (failUpdate) {
                var failure = new DAOException("update failed");
                Mockito.doThrow(failure).when(mapper).updateApplicationVersion(version);
                assertEquals(failure, assertThrows(DAOException.class, () -> dao.insertApplicationVersion(version)));
                assertEquals("original", Files.readString(apk));
            } else {
                assertEquals(VERSION_ID, dao.insertApplicationVersion(version));
                assertEquals("http://test/files/tenant/launcher.apk", version.getUrl());
                assertEquals("replacement", Files.readString(apk));
            }
            try (var files = Files.list(apk.getParent())) {
                assertEquals(List.of(apk), files.toList());
            }
        } finally {
            Files.deleteIfExists(upload);
        }
    }

    @Test
    void conversionRefreshesConfigurationsUsingTheNewCommonApp() {
        var app = stubApp();
        app.setPkg("launcher");
        var customer = new Customer();
        customer.setId(CUSTOMER_ID);
        when(customerDAO.findById(CUSTOMER_ID)).thenReturn(customer);
        when(mapper.findById(APP_ID)).thenReturn(app);
        Mockito.doAnswer(call -> {
            call.<Application>getArgument(0).setId(42);
            return null;
        }).when(mapper).insertApplication(Mockito.any());
        when(mapper.findConfigurationIdsUsingApplication(42)).thenReturn(List.of(30, 31));
        dao.turnApplicationIntoCommon_Transaction(APP_ID, new java.util.HashMap<>());
        verify(eventService).fireConfigurationUpdates(Set.of(30, 31));
    }

    @Test
    public void removeVersion_usedAsMainOnly_remapsMainAndDeletes() {
        when(mapper.findVersionById(VERSION_ID)).thenReturn(stubVersion());
        when(mapper.findById(APP_ID)).thenReturn(stubApp());
        when(mapper.isApplicationVersionUsedInConfigurationApplications(VERSION_ID)).thenReturn(false);
        // In use at detection, then cleared by the scoped rebind (normal case): the post-rebind
        // guard must see it no longer referenced so the delete proceeds.
        when(mapper.isApplicationVersionUsedAsMainApp(VERSION_ID)).thenReturn(true, false);
        when(mapper.isApplicationVersionUsedAsContentApp(VERSION_ID)).thenReturn(false);
        when(mapper.findReplacementVersionId(APP_ID, VERSION_ID, CUSTOMER_ID)).thenReturn(REPLACEMENT_ID);

        String returnedUrl = dao.removeApplicationVersionById(VERSION_ID);

        assertEquals(URL, returnedUrl);

        // A per-customer (non-common) app rebinds via the customer-scoped variant only.
        ArgumentCaptor<Integer> oldId = ArgumentCaptor.forClass(Integer.class);
        ArgumentCaptor<Integer> newId = ArgumentCaptor.forClass(Integer.class);
        ArgumentCaptor<Integer> custId = ArgumentCaptor.forClass(Integer.class);
        verify(mapper).changeConfigurationsMainApplicationForCustomer(
                oldId.capture(), newId.capture(), custId.capture());
        assertEquals(VERSION_ID, oldId.getValue());
        assertEquals(REPLACEMENT_ID, newId.getValue());
        assertEquals(CUSTOMER_ID, custId.getValue());

        verify(mapper, never()).changeConfigurationsContentApplicationForCustomer(any(), any(), any());
        verify(mapper, never()).changeConfigurationsMainApplication(any(), any());

        InOrder inOrder = Mockito.inOrder(mapper);
        inOrder.verify(mapper).changeConfigurationsMainApplicationForCustomer(VERSION_ID, REPLACEMENT_ID, CUSTOMER_ID);
        inOrder.verify(mapper).removeApplicationVersionById(VERSION_ID);
    }

    @Test
    public void removeVersion_usedAsContentOnly_remapsContentAndDeletes() {
        when(mapper.findVersionById(VERSION_ID)).thenReturn(stubVersion());
        when(mapper.findById(APP_ID)).thenReturn(stubApp());
        when(mapper.isApplicationVersionUsedInConfigurationApplications(VERSION_ID)).thenReturn(false);
        when(mapper.isApplicationVersionUsedAsMainApp(VERSION_ID)).thenReturn(false);
        // In use at detection, then cleared by the scoped rebind (normal case).
        when(mapper.isApplicationVersionUsedAsContentApp(VERSION_ID)).thenReturn(true, false);
        when(mapper.findReplacementVersionId(APP_ID, VERSION_ID, CUSTOMER_ID)).thenReturn(REPLACEMENT_ID);

        dao.removeApplicationVersionById(VERSION_ID);

        ArgumentCaptor<Integer> oldId = ArgumentCaptor.forClass(Integer.class);
        ArgumentCaptor<Integer> newId = ArgumentCaptor.forClass(Integer.class);
        ArgumentCaptor<Integer> custId = ArgumentCaptor.forClass(Integer.class);
        verify(mapper).changeConfigurationsContentApplicationForCustomer(
                oldId.capture(), newId.capture(), custId.capture());
        assertEquals(VERSION_ID, oldId.getValue());
        assertEquals(REPLACEMENT_ID, newId.getValue());
        assertEquals(CUSTOMER_ID, custId.getValue());

        verify(mapper, never()).changeConfigurationsMainApplicationForCustomer(any(), any(), any());

        InOrder inOrder = Mockito.inOrder(mapper);
        inOrder.verify(mapper).changeConfigurationsContentApplicationForCustomer(VERSION_ID, REPLACEMENT_ID, CUSTOMER_ID);
        inOrder.verify(mapper).removeApplicationVersionById(VERSION_ID);
    }

    @Test
    public void removeVersion_usedAsBoth_remapsBothWithSameReplacementAndDeletes() {
        when(mapper.findVersionById(VERSION_ID)).thenReturn(stubVersion());
        when(mapper.findById(APP_ID)).thenReturn(stubApp());
        when(mapper.isApplicationVersionUsedInConfigurationApplications(VERSION_ID)).thenReturn(false);
        // Both in use at detection, then cleared by the scoped rebind (normal case).
        when(mapper.isApplicationVersionUsedAsMainApp(VERSION_ID)).thenReturn(true, false);
        when(mapper.isApplicationVersionUsedAsContentApp(VERSION_ID)).thenReturn(true, false);
        when(mapper.findReplacementVersionId(APP_ID, VERSION_ID, CUSTOMER_ID)).thenReturn(REPLACEMENT_ID);

        dao.removeApplicationVersionById(VERSION_ID);

        // findReplacementVersionId must be called exactly once with (appId, excludeId, customerId)
        verify(mapper).findReplacementVersionId(eq(APP_ID), eq(VERSION_ID), eq(CUSTOMER_ID));

        ArgumentCaptor<Integer> mainNewId = ArgumentCaptor.forClass(Integer.class);
        ArgumentCaptor<Integer> contentNewId = ArgumentCaptor.forClass(Integer.class);
        verify(mapper).changeConfigurationsMainApplicationForCustomer(eq(VERSION_ID), mainNewId.capture(), eq(CUSTOMER_ID));
        verify(mapper).changeConfigurationsContentApplicationForCustomer(eq(VERSION_ID), contentNewId.capture(), eq(CUSTOMER_ID));

        // Both fields must be remapped to the same replacement id.
        assertEquals(REPLACEMENT_ID, mainNewId.getValue());
        assertEquals(REPLACEMENT_ID, contentNewId.getValue());
        assertEquals(mainNewId.getValue(), contentNewId.getValue());

        verify(mapper).removeApplicationVersionById(VERSION_ID);
    }

    @Test
    public void removeVersion_usedInConfigurationApplications_throwsAndDoesNotRemapOrDelete() {
        when(mapper.findVersionById(VERSION_ID)).thenReturn(stubVersion());
        when(mapper.findById(APP_ID)).thenReturn(stubApp());
        when(mapper.isApplicationVersionUsedInConfigurationApplications(VERSION_ID)).thenReturn(true);

        assertThrows(
                ApplicationReferenceExistsException.class,
                () -> dao.removeApplicationVersionById(VERSION_ID));

        verify(mapper, never()).changeConfigurationsMainApplicationForCustomer(any(), any(), any());
        verify(mapper, never()).changeConfigurationsContentApplicationForCustomer(any(), any(), any());
        verify(mapper, never()).findReplacementVersionId(any(), any(), any());
        verify(mapper, never()).removeApplicationVersionById(any());
    }

    @Test
    public void removeVersion_noReplacementAvailable_throwsAndDoesNotRemapOrDelete() {
        when(mapper.findVersionById(VERSION_ID)).thenReturn(stubVersion());
        when(mapper.findById(APP_ID)).thenReturn(stubApp());
        when(mapper.isApplicationVersionUsedInConfigurationApplications(VERSION_ID)).thenReturn(false);
        when(mapper.isApplicationVersionUsedAsMainApp(VERSION_ID)).thenReturn(true);
        when(mapper.isApplicationVersionUsedAsContentApp(VERSION_ID)).thenReturn(false);
        when(mapper.findReplacementVersionId(APP_ID, VERSION_ID, CUSTOMER_ID)).thenReturn(null);

        assertThrows(
                ApplicationReferenceExistsException.class,
                () -> dao.removeApplicationVersionById(VERSION_ID));

        // Explicit assertion: lookup happened with the right arguments, but the result
        // (null) must prevent any UPDATE or DELETE.
        verify(mapper).findReplacementVersionId(eq(APP_ID), eq(VERSION_ID), eq(CUSTOMER_ID));
        verify(mapper, never()).changeConfigurationsMainApplicationForCustomer(any(), any(), any());
        verify(mapper, never()).changeConfigurationsContentApplicationForCustomer(any(), any(), any());
        verify(mapper, never()).removeApplicationVersionById(any());
    }

    @Test
    public void removeVersion_stillReferencedByAnotherTenantAfterRebind_throwsAndDoesNotDelete() {
        // Pre-existing cross-tenant data: another customer's configuration still references this
        // per-customer version. The scoped rebind fixes the owner's configs, but the global re-check
        // still finds the stray reference, so the delete aborts with the domain exception instead of
        // hitting a raw FK violation. (The app cannot create this state via normal use.)
        when(mapper.findVersionById(VERSION_ID)).thenReturn(stubVersion());
        when(mapper.findById(APP_ID)).thenReturn(stubApp());
        when(mapper.isApplicationVersionUsedInConfigurationApplications(VERSION_ID)).thenReturn(false);
        // Still reported in use AFTER the scoped rebind (constant true) = stray cross-tenant reference.
        when(mapper.isApplicationVersionUsedAsMainApp(VERSION_ID)).thenReturn(true);
        when(mapper.isApplicationVersionUsedAsContentApp(VERSION_ID)).thenReturn(false);
        when(mapper.findReplacementVersionId(APP_ID, VERSION_ID, CUSTOMER_ID)).thenReturn(REPLACEMENT_ID);

        assertThrows(
                ApplicationReferenceExistsException.class,
                () -> dao.removeApplicationVersionById(VERSION_ID));

        // The owner's configs were rebound (detection passed), but the row was NOT deleted —
        // the global post-rebind guard blocked it.
        verify(mapper).changeConfigurationsMainApplicationForCustomer(VERSION_ID, REPLACEMENT_ID, CUSTOMER_ID);
        verify(mapper, never()).removeApplicationVersionById(VERSION_ID);
    }

    @Test
    public void removeVersion_deletingLatest_recalculatesAndAutoUpdates() {
        // Deleting the version that IS the application's current latestVersion exercises
        // the recalc + doAutoUpdateToApplicationVersion branch at ApplicationDAO.java:864.
        Application appBefore = new Application();
        appBefore.setId(APP_ID);
        appBefore.setCustomerId(CUSTOMER_ID);
        appBefore.setLatestVersion(VERSION_ID); // deleting the latest

        Application appAfter = new Application();
        appAfter.setId(APP_ID);
        appAfter.setCustomerId(CUSTOMER_ID);
        appAfter.setLatestVersion(REPLACEMENT_ID); // after recalc the new latest

        ApplicationVersion newLatestVersion = new ApplicationVersion();
        newLatestVersion.setId(REPLACEMENT_ID);
        newLatestVersion.setApplicationId(APP_ID);

        when(mapper.findVersionById(VERSION_ID)).thenReturn(stubVersion());
        when(mapper.findVersionById(REPLACEMENT_ID)).thenReturn(newLatestVersion);
        when(mapper.findById(APP_ID)).thenReturn(appBefore, appAfter);
        when(mapper.isApplicationVersionUsedInConfigurationApplications(VERSION_ID)).thenReturn(false);
        // In use at detection, then cleared by the scoped rebind (normal case).
        when(mapper.isApplicationVersionUsedAsMainApp(VERSION_ID)).thenReturn(true, false);
        when(mapper.isApplicationVersionUsedAsContentApp(VERSION_ID)).thenReturn(false);
        when(mapper.findReplacementVersionId(APP_ID, VERSION_ID, CUSTOMER_ID)).thenReturn(REPLACEMENT_ID);

        dao.removeApplicationVersionById(VERSION_ID);

        InOrder inOrder = Mockito.inOrder(mapper);
        inOrder.verify(mapper).changeConfigurationsMainApplicationForCustomer(VERSION_ID, REPLACEMENT_ID, CUSTOMER_ID);
        inOrder.verify(mapper).removeApplicationVersionById(VERSION_ID);
        inOrder.verify(mapper).recalculateLatestVersion(APP_ID);

        // doAutoUpdateToApplicationVersion fires for the new latest.
        verify(mapper).autoUpdateConfigurationsApplication(eq(APP_ID), eq(REPLACEMENT_ID));
        verify(mapper).autoUpdateConfigurationsMainApplication(eq(APP_ID), eq(REPLACEMENT_ID));
        verify(mapper).autoUpdateConfigurationsContentApplication(eq(APP_ID), eq(REPLACEMENT_ID));
    }

    private ApplicationVersion versionForCleanup() {
        Customer customer = new Customer();
        customer.setFilesDir("tenant");
        when(customerDAO.findById(CUSTOMER_ID)).thenReturn(customer);
        ApplicationVersion version = stubVersion();
        when(mapper.findVersionById(VERSION_ID)).thenReturn(version);
        when(mapper.findById(APP_ID)).thenReturn(stubApp());
        return version;
    }

    @Test
    void missingCustomerSkipsFileCleanup() {
        versionForCleanup().setUrl("http://test/files/tenant/shared.apk");
        when(customerDAO.findById(CUSTOMER_ID)).thenReturn(null);
        dao.removeApplicationVersionByIdWithAPKFile(VERSION_ID);
        verify(mapper).removeApplicationVersionById(VERSION_ID);
        verify(mapper, never()).findReferencedApkUrls(any());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.NullAndEmptySource
    void rootCustomerCanRemoveUnusedApk(String directory, @TempDir Path root) throws Exception {
        dao = new ApplicationDAO(mapper, customerDAO, root.toString(), "http://test", "http://trusted", apkFileAnalyzer, eventService);
        Path file = Files.createFile(root.resolve("unused.apk"));
        versionForCleanup().setUrl("http://test/files/unused.apk");
        Customer customer = new Customer();
        customer.setFilesDir(directory);
        when(customerDAO.findById(CUSTOMER_ID)).thenReturn(customer);
        dao.removeApplicationVersionByIdWithAPKFile(VERSION_ID);
        assertFalse(Files.exists(file));
    }

    @Test
    void batchesDistinctLocalUrlsAfterDeletionAndPreservesSharedFile(@TempDir Path root) throws Exception {
        dao = new ApplicationDAO(mapper, customerDAO, root.toString(), "http://test", "http://trusted", apkFileAnalyzer, eventService);
        Path dir = Files.createDirectory(root.resolve("tenant"));
        Path shared = Files.createFile(dir.resolve("shared.apk"));
        Path unused = Files.createFile(dir.resolve("unused.apk"));
        var version = versionForCleanup();
        version.setUrl("http://test/files/tenant/shared.apk");
        version.setUrlArm64(version.getUrl());
        version.setUrlArmeabi("http://test/files/tenant/unused.apk");
        when(mapper.findReferencedApkUrls(any(String[].class))).thenReturn(List.of(version.getUrl()));

        dao.removeApplicationVersionByIdWithAPKFile(VERSION_ID);

        var urls = ArgumentCaptor.forClass(String[].class);
        InOrder order = Mockito.inOrder(mapper);
        order.verify(mapper).removeApplicationVersionById(VERSION_ID);
        order.verify(mapper).findReferencedApkUrls(urls.capture());
        assertEquals(2, urls.getValue().length);
        assertTrue(Files.exists(shared));
        assertFalse(Files.exists(unused));
    }

    @Test
    void legacyDoubleSlashUrlsUseTheSameReferenceCheckAndFile(@TempDir Path root) throws Exception {
        dao = new ApplicationDAO(mapper, customerDAO, root.toString(), "http://test", "http://trusted", apkFileAnalyzer, eventService);
        Path dir = Files.createDirectory(root.resolve("tenant"));
        Path shared = Files.createFile(dir.resolve("shared.apk"));
        Path unused = Files.createFile(dir.resolve("unused.apk"));
        var version = versionForCleanup();
        version.setUrl("http://test/files/tenant//shared.apk");
        version.setUrlArm64("http://test/files/tenant//unused.apk");
        when(mapper.findReferencedApkUrls(any(String[].class))).thenReturn(List.of("http://test/files/tenant/shared.apk"));
        dao.removeApplicationVersionByIdWithAPKFile(VERSION_ID);
        assertTrue(Files.exists(shared));
        assertFalse(Files.exists(unused));
    }

    @Test
    void skipsExternalAndNullUrls() {
        versionForCleanup();
        dao.removeApplicationVersionByIdWithAPKFile(VERSION_ID);
        verify(mapper, never()).findReferencedApkUrls(any());
    }

    @Test
    void rejectsTraversalAndSymlinkTargets(@TempDir Path root) throws Exception {
        dao = new ApplicationDAO(mapper, customerDAO, root.toString(), "http://test", "http://trusted", apkFileAnalyzer, eventService);
        Path dir = Files.createDirectory(root.resolve("tenant"));
        Path outside = Files.createFile(root.resolve("other.apk"));
        Path link = Files.createSymbolicLink(dir.resolve("alias.apk"), outside);
        var version = versionForCleanup();
        version.setUrl("http://test/files/tenant/../other.apk");
        version.setUrlArm64("http://test/files/tenant/alias.apk");
        dao.removeApplicationVersionByIdWithAPKFile(VERSION_ID);
        assertTrue(Files.exists(outside));
        assertTrue(Files.isSymbolicLink(link));
    }

    @Test
    void removeApplicationVersionFiresUpdatesForReboundConfigurations() {
        ApplicationVersion version = stubVersion();
        Application app = stubApp();
        when(mapper.findVersionById(VERSION_ID)).thenReturn(version);
        when(mapper.findById(APP_ID)).thenReturn(app);
        when(mapper.isApplicationVersionUsedInConfigurationApplications(VERSION_ID)).thenReturn(false);
        when(mapper.isApplicationVersionUsedAsMainApp(VERSION_ID)).thenReturn(true, false);
        when(mapper.isApplicationVersionUsedAsContentApp(VERSION_ID)).thenReturn(false);
        when(mapper.findReplacementVersionId(APP_ID, VERSION_ID, CUSTOMER_ID)).thenReturn(REPLACEMENT_ID);
        when(mapper.findConfigurationIdsUsingVersion(VERSION_ID)).thenReturn(List.of(10, 11));

        dao.removeApplicationVersionById(VERSION_ID);

        verify(eventService).fireConfigurationUpdates(Set.of(10, 11));
    }
}
