/*
 *
 * Headwind MDM: Open Source Android MDM Software
 * https://h-mdm.com
 *
 * Copyright (C) 2019 Headwind Solutions LLC (https://h-mdm.com)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *       http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 */

package com.hmdm.persistence;

import com.google.common.util.concurrent.Striped;
import com.google.inject.Inject;
import com.hmdm.event.EventService;

import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.Lock;
import java.util.stream.Collectors;

import com.google.inject.Singleton;
import jakarta.inject.Named;
import com.hmdm.persistence.domain.ApplicationVersion;
import com.hmdm.persistence.domain.User;
import com.hmdm.rest.json.APKFileDetails;
import com.hmdm.rest.json.ApplicationConfigurationLink;
import com.hmdm.rest.json.ApplicationVersionConfigurationLink;
import com.hmdm.rest.json.LinkConfigurationsToAppRequest;
import com.hmdm.rest.json.LinkConfigurationsToAppVersionRequest;
import com.hmdm.rest.json.LookupItem;
import com.hmdm.util.*;
import org.apache.commons.codec.digest.DigestUtils;
import org.mybatis.guice.transactional.Transactional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.hmdm.persistence.domain.Application;
import com.hmdm.persistence.domain.ApplicationCategory;
import com.hmdm.persistence.domain.Customer;
import com.hmdm.persistence.mapper.ApplicationMapper;
import com.hmdm.security.SecurityContext;
import com.hmdm.security.SecurityException;

import jakarta.validation.constraints.NotNull;

@Singleton
public class ApplicationDAO extends AbstractLinkedDAO<Application, ApplicationConfigurationLink> {

    private static final Logger log = LoggerFactory.getLogger(ApplicationDAO.class);

    private final EventService eventService;
    private final ApplicationMapper mapper;
    private final CustomerDAO customerDAO;
    private final String filesDirectory;
    private final String baseUrl;
    private final String apkTrustedUrl;
    private final Striped<Lock> apkLocks = Striped.lock(64);
    private APKFileAnalyzer apkFileAnalyzer;

    @Inject
    public ApplicationDAO(ApplicationMapper mapper, CustomerDAO customerDAO,
                          @Named("files.directory") String filesDirectory,
                          @Named("base.url") String baseUrl,
                          @Named("apk.trusted.url") String apkTrustedUrl,
                          APKFileAnalyzer apkFileAnalyzer,
                          EventService eventService) {
        this.mapper = mapper;
        this.customerDAO = customerDAO;
        this.filesDirectory = filesDirectory;
        this.baseUrl = baseUrl;
        this.apkTrustedUrl = apkTrustedUrl;
        this.apkFileAnalyzer = apkFileAnalyzer;
        this.eventService = eventService;
    }

    public List<Application> getAllApplications() {
        return getList(this.mapper::getAllApplications);
    }

    public List<Application> getAllApplicationsByValue(String value) {
        return getList(customerId -> this.mapper.getAllApplicationsByValue(customerId, "%" + value + "%"));
    }

    public List<Application> getAllApplicationsByUrl(String url) {
        List<Application> appList = getList(customerId -> this.mapper.getAllApplicationsByUrl(customerId, url));
        if (appList == null || appList.size() == 0) {
            // There's an issue with the last slash, it's sometimes duplicated!
            int i = url.lastIndexOf('/');
            if (i != -1) {
                String url1 = url.substring(0, i) + '/' + url.substring(i);
                return getList(customerId -> this.mapper.getAllApplicationsByUrl(customerId, url1));
            }
        }
        return appList;
    }

    /**
     * <p>Creates new application record in DB.</p>
     *
     * @param application an application record to be created.
     * @throws DuplicateApplicationException if another application record with same package ID and version already
     *         exists either for current or master customer account.
     */
    @Transactional
    public int insertApplication(Application application) {
        log.debug("Entering #insertApplication: application = {}", application);

        // If an APK-file was set for new app then make the file available in Files area and parse the app parameters
        // from it (package ID, version)
        final String filePath = application.getFilePath();
        if (filePath != null && !filePath.trim().isEmpty()) {
            if (!FileUtil.isUploadedTmpFile(filePath, System.getProperty("java.io.tmpdir"))) {
                log.error("Rejecting application APK outside temp directory: {}", filePath);
                throw new DAOException("Invalid uploaded .apk-file path");
            }
            final int customerId = SecurityContext.get().getCurrentUser().get().getCustomerId();
            Customer customer = customerDAO.findById(customerId);

            File movedFile = null;
            try {
                movedFile = FileUtil.moveFile(customer, filesDirectory, null, filePath);
            } catch (FileExistsException e) {
                FileUtil.deleteFile(customer, filesDirectory, FileUtil.getNameFromTmpPath(filePath));
                movedFile = FileUtil.moveFile(customer, filesDirectory, null, filePath);
            }
            if (movedFile != null) {
                final String fileName = movedFile.getAbsolutePath();
                final APKFileDetails apkFileDetails = this.apkFileAnalyzer.analyzeFile(fileName);

                // If URL is not specified explicitly for new app then set the application URL to reference to that
                // file
                if ((application.getUrl() == null || application.getUrl().trim().isEmpty())) {
                    application.setUrl(FileUtil.createFileUrl(this.baseUrl, customer.getFilesDir(), movedFile.getName()));
                }

                application.setPkg(apkFileDetails.getPkg());
                application.setVersion(apkFileDetails.getVersion());
                // APK architecture is determined on a previous step, and can be overridden by user's request
                //application.setArch(apkFileDetails.getArch());
            } else {
                log.error("Could not move the uploaded .apk-file {}", filePath);
                throw new DAOException("Could not move the uploaded .apk-file");
            }
        }

        insertRecord(application, this.mapper::insertApplication);
        final ApplicationVersion applicationVersion = new ApplicationVersion(application);

        this.mapper.insertApplicationVersion(applicationVersion);
        this.mapper.recalculateLatestVersion(application.getId());

        return application.getId();
    }

    /**
     * <p>Creates new application record in DB.</p>
     *
     * @param application an application record to be created.
     */
    @Transactional
    public int insertWebApplication(Application application) {
        log.debug("Entering #insertWebApplication: application = {}", application);

        final Optional<Integer> currentCustomerId = SecurityContext.get().getCurrentCustomerId();
        if (currentCustomerId.isPresent()) {
            String pkg;
            Long count;
            do {
                pkg = DigestUtils.sha1Hex(application.getUrl() + System.currentTimeMillis());
                count = this.mapper.countByPackageId(currentCustomerId.get(), pkg);
            } while (count > 0);

            application.setPkg(pkg);
            application.setVersion("0");

            insertRecord(application, this.mapper::insertApplication);

            final ApplicationVersion applicationVersion = new ApplicationVersion(application);

            this.mapper.insertApplicationVersion(applicationVersion);
            this.mapper.recalculateLatestVersion(application.getId());

            return application.getId();
        } else {
            throw SecurityException.onAnonymousAccess();
        }
    }

    /**
     * <p>Checks if another application with same package ID and version already exists or not.</p>
     *
     * @param application an application to check against duplicates.
     * @throws DuplicateApplicationException if a duplicated application is found.
     */
    private void guardDuplicateApp(Application application) {
        if (application.getPkg() != null && application.getVersion() != null) {
            final List<Application> dbApps = findByPackageIdAndVersion(application.getPkg(), application.getVersion());
            if (!dbApps.isEmpty()) {
                throw new DuplicateApplicationException(application.getPkg(), application.getVersion(), dbApps.get(0).getCustomerId());
            }
        }
    }

    /**
     * <p>Checks if another application version with same version number already exists for specified application or
     * not.</p>
     *
     * @param application an application to check against duplicates.
     * @param version an application version to check against duplicates.
     * @throws DuplicateApplicationException if a duplicated application is found.
     */
    private void guardDuplicateAppVersion(Application application, ApplicationVersion version) {
        if (getDuplicateAppVersion(application, version) != 0) {
            throw new DuplicateApplicationException(application.getPkg(), version.getVersion(), application.getCustomerId());
        }
    }

    /**
     * <p>Checks if another application version with same version number already exists for specified application or
     * not.</p>
     *
     * @param application an application to check against duplicates.
     * @param version an application version to check against duplicates.
     * @return id of a duplicated application if found, otherwise 0
     */
    private int getDuplicateAppVersion(Application application, ApplicationVersion version) {
        return this.mapper.getDuplicateVersionForApp(
                application.getId(), version.getId() == null ? -1 : version.getId(), version.getVersion()
        );
    }

    /**
     * <p>Checks if another application with same package ID and version already exists or not.</p>
     *
     * @param application an application to check against duplicates.
     * @throws DuplicateApplicationException if a duplicated application is found.
     */
//    private void guardDowngradeAppVersion(Application application) {
//        if (application.getPkg() != null && application.getVersion() != null) {
//            final List<Application> dbApps = findByPackageIdAndNewerVersion(application.getPkg(), application.getVersion());
//            if (!dbApps.isEmpty()) {
//                throw new RecentApplicationVersionExistsException(application.getPkg(), application.getVersion(), dbApps.get(0).getCustomerId());
//            }
//        }
//    }

    /**
     * <p>Checks if another application with same package ID and version already exists or not.</p>
     *
     * @param application an application to check against duplicates.
     * @throws DuplicateApplicationException if a duplicated application is found.
     */
//    private void guardDowngradeAppVersion(Application application, ApplicationVersion version) {
//        if (application.getPkg() != null && version.getVersion() != null) {
//            final List<Application> dbApps = findByPackageIdAndNewerVersion(application.getPkg(), version.getVersion());
//            if (!dbApps.isEmpty()) {
//                throw new RecentApplicationVersionExistsException(application.getPkg(), version.getVersion(), dbApps.get(0).getCustomerId());
//            }
//        }
//    }

    /**
     * <p>Updates existing application record in DB.</p>
     *
     * @param application an application record to be updated.
     * @throws DuplicateApplicationException if another application record with same package ID and version already
     *         exists either for current or master customer account.
     */
    @Transactional
    public void updateApplication(Application application) {
        updateRecord(application, this.mapper::findById, this.mapper::updateApplication, SecurityException::onApplicationAccessViolation);
    }

    /**
     * <p>Updates existing web application record in DB.</p>
     *
     * @param application an application record to be updated.
     * @throws DuplicateApplicationException if another application record with same package ID and version already
     *         exists either for current or master customer account.
     */
    @Transactional
    public void updateWebApplication(Application application) {
        final Optional<Integer> currentCustomerId = SecurityContext.get().getCurrentCustomerId();
        if (currentCustomerId.isPresent()) {
            final Application dbDevice = this.mapper.findById(application.getId());
            application.setPkg(dbDevice.getPkg());
            application.setVersion("0");

            updateRecord(application, this.mapper::findById, this.mapper::updateApplication, SecurityException::onApplicationAccessViolation);
        } else {
            throw SecurityException.onAnonymousAccess();
        }
    }

    /**
     * <p>Updates existing application version record in DB.</p>
     *
     * @param applicationVersion an application version record to be updated.
     * @throws DuplicateApplicationException if another application record with same package ID and version already
     *         exists either for current or master customer account.
     */
    public void updateApplicationVersion(ApplicationVersion applicationVersion) {
        eventService.fireConfigurationUpdates(updateApplicationVersionRecord(applicationVersion));
    }

    @Transactional
    protected Set<Integer> updateApplicationVersionRecord(ApplicationVersion applicationVersion) {
        // The version is updated by its ID, so the stored version must belong to the submitted application;
        // otherwise a version of another customer's application could be changed
        final ApplicationVersion dbApplicationVersion = applicationVersion.getId() != null ?
                this.mapper.findVersionById(applicationVersion.getId()) : null;
        if (dbApplicationVersion == null || applicationVersion.getApplicationId() == null ||
                !applicationVersion.getApplicationId().equals(dbApplicationVersion.getApplicationId())) {
            throw SecurityException.onApplicationVersionAccessViolation(
                    applicationVersion.getId() != null ? applicationVersion.getId() : 0);
        }

        // The application must belong to the current customer (super-admin may manage any customer's application)
        final Application application = this.mapper.findById(applicationVersion.getApplicationId());
        if (application == null || SecurityContext.get().getCurrentUser()
                .map(u -> !u.isSuperAdmin() && u.getCustomerId() != application.getCustomerId())
                .orElse(true)) {
            throw SecurityException.onApplicationAccessViolation(applicationVersion.getApplicationId());
        }

        guardDuplicateAppVersion(application, applicationVersion);

        String existingUrl = dbApplicationVersion.getUrl();
        if (existingUrl != null && existingUrl.trim().isEmpty()) {
            existingUrl = null;
        }

        if (applicationVersion.getUrl() != null && applicationVersion.getUrl().trim().isEmpty()) {
            applicationVersion.setUrl(null);
        }
        final String newUrl = applicationVersion.getUrl();

        boolean urlChanged = newUrl == null && existingUrl != null ||
                newUrl != null && existingUrl == null ||
                newUrl != null && !newUrl.equals(existingUrl);
        boolean isTrustedUrl = newUrl != null && !apkTrustedUrl.equals("") &&
                newUrl.startsWith(apkTrustedUrl);
        if (urlChanged && !isTrustedUrl) {
            applicationVersion.setApkHash(null);
        } else {
            applicationVersion.setApkHash(dbApplicationVersion.getApkHash());
        }

        final Integer currentLatestVersionId = application.getLatestVersion();
        final Set<Integer> affected = new LinkedHashSet<>(this.mapper.findConfigurationIdsUsingVersion(applicationVersion.getId()));

        this.mapper.updateApplicationVersion(applicationVersion);
        this.mapper.recalculateLatestVersion(application.getId());

        final Integer newLatestVersionId = this.mapper.findById(applicationVersion.getApplicationId()).getLatestVersion();
        if (!Objects.equals(currentLatestVersionId, newLatestVersionId) && newLatestVersionId != null) {
            affected.addAll(this.mapper.findAutoUpdateConfigurationIdsForApplication(application.getId()));
            final ApplicationVersion newLatestVersion = this.mapper.findVersionById(newLatestVersionId);
            doAutoUpdateToApplicationVersion(newLatestVersion);
        }
        return affected;
    }

    /**
     * <p>Removes the application referenced by the specified ID. The associated application versions are removed as
     * well.</p>
     *
     * @param id an ID of an application to delete.
     * @throws SecurityException if current user is not granted a permission to delete the specified application.
     */
    public void removeApplicationById(Integer id, boolean removeApk) {
        Application existing = this.mapper.findById(id);
        Integer ownerCustomerId = existing != null ? existing.getCustomerId() : null;
        List<ApplicationVersion> versions = this.removeApplicationRecordById(id);

        if (removeApk) {
            Integer customerId = ownerCustomerId != null
                    ? ownerCustomerId
                    : SecurityContext.get().getCurrentCustomerId().orElse(null);
            if (customerId != null) {
                Customer customer = customerDAO.findById(customerId);
                removeUnusedApks(customer, versions);
            }
        }
    }

    @Transactional
    protected List<ApplicationVersion> removeApplicationRecordById(Integer id) {
        Application dbApplication = this.mapper.findById(id);
        if (dbApplication != null && dbApplication.isCommonApplication()) {
            if (!SecurityContext.get().isSuperAdmin()) {
                throw SecurityException.onAdminDataAccessViolation("delete common application");
            }
        }

        boolean used = this.mapper.isApplicationUsedInConfigurations(id);
        if (used) {
            throw new ApplicationReferenceExistsException(id, "configurations");
        }

        List<ApplicationVersion> versions = getApplicationVersions(id);

        updateById(
                id,
                this::findById,
                (record) -> this.mapper.removeApplicationById(record.getId()),
                SecurityException::onApplicationAccessViolation
        );

        return versions;
    }

    private void removeUnusedApks(Customer customer, List<ApplicationVersion> versions) {
        if (customer == null) return;
        Map<String, String> candidates = new HashMap<>();
        for (ApplicationVersion version : versions) {
            for (String url : getVersionUrls(version)) {
                String path = FileUtil.translateURLToLocalFilePath(customer, url, baseUrl);
                if (path != null && !path.isEmpty()) candidates.put(url, path);
            }
        }
        if (candidates.isEmpty()) return;

        mapper.findReferencedApkUrls(candidates.keySet().toArray(String[]::new)).forEach(candidates::remove);
        if (candidates.isEmpty()) return;

        final Path base;
        try {
            Path root = Path.of(filesDirectory).toRealPath();
            String directory = customer.getFilesDir();
            base = directory == null || directory.isEmpty() ? root : root.resolve(directory);
            if (!base.startsWith(root) || !base.equals(base.toRealPath())) return;
        } catch (IOException | InvalidPathException e) {
            log.warn("Could not resolve customer directory for APK cleanup", e);
            return;
        }
        for (String path : candidates.values()) {
            try {
                Path relative = Path.of(path);
                // Only unlink the exact local file. Reject traversal and symlink aliases.
                if (relative.isAbsolute() || !relative.toString().equals(path) || !relative.normalize().equals(relative)) continue;
                Path file = base.resolve(relative);
                if (file.startsWith(base) && Files.isRegularFile(file) && file.equals(file.toRealPath())) {
                    Files.delete(file);
                }
            } catch (IOException | InvalidPathException e) {
                log.warn("Could not delete unused APK {}", path, e);
            }
        }
    }

    public List<ApplicationConfigurationLink> getApplicationConfigurations(Integer id) {
        final int userId = SecurityContext.get().getCurrentUser().get().getId();
        return getLinkedList(
                id,
                this::findById,
                customerId -> this.mapper.getApplicationConfigurations(customerId, userId, id),
                SecurityException::onApplicationAccessViolation
        );
    }

    public List<ApplicationVersionConfigurationLink> getApplicationVersionConfigurations(Integer versionId) {
        final ApplicationVersion applicationVersion = findApplicationVersionById(versionId);
        final Application application = this.mapper.findById(applicationVersion.getApplicationId());
        final User user = SecurityContext.get().getCurrentUser().get();
        final int userCustomerId = user.getCustomerId();

        if (application.isCommon() || application.getCustomerId() == userCustomerId) {
            return this.mapper.getApplicationVersionConfigurationsWithCandidates(userCustomerId, user.getId(),
                    application.getId(), versionId);
        } else {
            throw SecurityException.onApplicationAccessViolation(application);
        }
    }

    public void updateApplicationConfigurations(LinkConfigurationsToAppRequest request) {
        eventService.fireConfigurationUpdates(updateApplicationLinks(request));
    }

    // The background listener reads through a separate session, so dispatch after commit.
    @Transactional
    protected Set<Integer> updateApplicationLinks(LinkConfigurationsToAppRequest request) {
        if (request == null) {
            throw SecurityException.onApplicationAccessViolation(0);
        }
        final User currentUser = SecurityContext.get().getCurrentUser()
                .orElseThrow(SecurityException::onAnonymousAccess);
        final int customerId = currentUser.getCustomerId();
        int appId = request.getApplicationId();
        if (appId <= 0 || mapper.countAccessibleApplications(customerId, new Integer[]{appId}) != 1) {
            throw SecurityException.onApplicationAccessViolation(appId);
        }
        var requestedLinks = request.getConfigurations();
        if (requestedLinks == null || requestedLinks.isEmpty()) return Set.of();

        Set<Integer> configIds = new LinkedHashSet<>();
        for (var link : requestedLinks) {
            if (link == null) continue;
            if (link.getApplicationId() != 0 && link.getApplicationId() != appId) {
                throw SecurityException.onApplicationAccessViolation(link.getApplicationId());
            }
            configIds.add(link.getConfigurationId());
        }
        Integer[] ids = configIds.toArray(Integer[]::new);
        if (mapper.countAccessibleConfigurations(customerId, currentUser.getId(), ids) != ids.length) {
            throw SecurityException.onCustomerDataAccessViolation(customerId, 0, "configuration");
        }

        var actionable = requestedLinks.stream().filter(link -> link != null && link.getAction() >= 0
                && (link.getId() != null || link.getAction() != 0)).toList();
        if (actionable.isEmpty()) return Set.of();
        Integer[] targets = actionable.stream().map(ApplicationConfigurationLink::getConfigurationId)
                .distinct().toArray(Integer[]::new);
        if (mapper.lockAssignmentConfigurations(customerId, currentUser.getId(), targets, null).size() != targets.length) {
            throw SecurityException.onCustomerDataAccessViolation(customerId, 0, "configuration");
        }
        var existing = mapper.lockApplicationLinks(appId, targets).stream()
                .collect(Collectors.toMap(ApplicationConfigurationLink::getId, link -> link));
        Map<Integer, ApplicationConfigurationLink> assigned = new HashMap<>();
        existing.values().forEach(link -> assigned.put(link.getConfigurationId(), link));
        Set<Integer> affected = new LinkedHashSet<>();
        List<ApplicationConfigurationLink> newLinks = new ArrayList<>();
        for (var link : actionable) {
            // A retry after a lost response still carries a null link ID.
            var previous = link.getId() == null ? assigned.get(link.getConfigurationId()) : existing.get(link.getId());
            if (link.getId() != null && (previous == null || previous.getConfigurationId() != link.getConfigurationId())) {
                throw SecurityException.onConfigurationAccessViolation(link.getConfigurationId());
            }
            if (previous != null && previous.getAction() == link.getAction()
                    && previous.isRemove() == link.isRemove()
                    && Objects.equals(previous.getShowIcon(), link.getShowIcon())) continue;
            if (previous != null && link.getId() == null) {
                throw SecurityException.onConfigurationAccessViolation(link.getConfigurationId());
            }

            if (link.getAction() == 1) {
                mapper.deleteApplicationConfigurationLinksForSamePkg(appId, link.getConfigurationId());
            }
            if (previous == null) {
                newLinks.add(link);
                assigned.put(link.getConfigurationId(), link);
            } else if (link.getAction() == 0) {
                mapper.deleteAccessibleApplicationConfigurationLink(link.getId(), customerId, currentUser.getId());
            } else {
                mapper.updateAccessibleApplicationConfigurationLink(link, customerId, currentUser.getId());
            }
            affected.add(link.getConfigurationId());
        }
        insertApplicationConfigurations(appId, newLinks);
        recheckConfigurationApplications(affected);
        return affected;
    }

    public void updateApplicationVersionConfigurations(LinkConfigurationsToAppVersionRequest request, User user) {
        updateApplicationVersionConfigurationsAndReturnAffected(request, user);
    }

    public Set<Integer> updateApplicationVersionConfigurationsAndReturnAffected(
            LinkConfigurationsToAppVersionRequest request, User user) {
        Set<Integer> affected = updateVersionLinks(request, user);
        eventService.fireConfigurationUpdates(affected);
        return affected;
    }

    @Transactional
    protected Set<Integer> updateVersionLinks(LinkConfigurationsToAppVersionRequest request, User user) {
        final int applicationVersionId = request.getApplicationVersionId();
        Integer[] locked = lockVersionConfigurations(request, user);
        Map<Integer, Integer> previous = new HashMap<>();
        for (var link : mapper.deleteLockedVersionLinks(applicationVersionId, locked)) {
            previous.put(link.getConfigurationId(), link.getAction());
        }
        Set<Integer> affected = new LinkedHashSet<>(previous.keySet());

        // If this version is set for installation, then other versions of same app must be set for de-installation
        final List<ApplicationVersionConfigurationLink> configurations = request.getConfigurations();
        configurations.forEach(link -> {
            if (Objects.equals(previous.get(link.getConfigurationId()), link.getAction())) {
                affected.remove(link.getConfigurationId());
            } else {
                affected.add(link.getConfigurationId());
            }
            if (link.getAction() == 1) {
                final int uninstalledCount = this.mapper.uninstallOtherVersions(applicationVersionId, link.getConfigurationId());
                if (uninstalledCount > 0) {
                    affected.add(link.getConfigurationId());
                }
                log.debug("Uninstalled {} application versions of application #{} ({}) for configuration #{} ({})",
                        uninstalledCount, link.getApplicationId(), link.getApplicationName(),
                        link.getConfigurationId(), link.getConfigurationName());
            }
        });

        this.insertApplicationVersionConfigurations(applicationVersionId, configurations);
        recheckConfigurationApplications(affected);
        return affected;
    }

    private void recheckConfigurationApplications(Set<Integer> configurationIds) {
        if (configurationIds.isEmpty()) return;
        Integer[] ids = configurationIds.toArray(Integer[]::new);
        mapper.recheckMainApplicationsByConfigurationIds(ids);
        mapper.recheckContentApplicationsByConfigurationIds(ids);
    }

    /**
     * <p>Checks that the application version belongs to the current customer (or is common) and that every requested
     * configuration is one of the configurations available to the user (own customer, limited to the user's
     * configurations if the access is restricted).</p>
     *
     * @throws SecurityException if the version or any of the configurations is not accessible.
     */
    private Integer[] lockVersionConfigurations(LinkConfigurationsToAppVersionRequest request, User user) {
        final int applicationVersionId = request.getApplicationVersionId();
        User currentUser = SecurityContext.get().getCurrentUser().orElseThrow(SecurityException::onAnonymousAccess);
        if (!Objects.equals(currentUser.getId(), user.getId()) || !Objects.equals(currentUser.getCustomerId(), user.getCustomerId())) {
            throw SecurityException.onApplicationVersionAccessViolation(applicationVersionId);
        }
        final ApplicationVersion applicationVersion = findApplicationVersionById(applicationVersionId);
        final Application application = applicationVersion != null ?
                this.mapper.findById(applicationVersion.getApplicationId()) : null;
        if (application == null) {
            throw SecurityException.onApplicationVersionAccessViolation(applicationVersionId);
        }
        if (!application.isCommon() && application.getCustomerId() != user.getCustomerId()) {
            throw SecurityException.onApplicationAccessViolation(application);
        }
        // Even disjoint replacements must see the preceding save's omitted links in a fresh snapshot.
        if (mapper.lockAssignmentVersion(application.getId(), applicationVersionId) == null) {
            throw SecurityException.onApplicationVersionAccessViolation(applicationVersionId);
        }
        Integer[] submitted = request.getConfigurations().stream().map(ApplicationVersionConfigurationLink::getConfigurationId)
                .distinct().toArray(Integer[]::new);
        var locked = new HashSet<>(mapper.lockAssignmentConfigurations(user.getCustomerId(), user.getId(),
                submitted, applicationVersionId));
        for (Integer id : submitted) {
            if (!locked.contains(id)) throw SecurityException.onConfigurationAccessViolation(id);
        }
        return locked.toArray(Integer[]::new);
    }

    public void removeApplicationConfigurationsByVersionId(Integer applicationVersionId, User user) {
        final ApplicationVersion applicationVersion = findApplicationVersionById(applicationVersionId);
        final Application application = this.mapper.findById(applicationVersion.getApplicationId());
        final int userCustomerId = SecurityContext.get().getCurrentUser().get().getCustomerId();

        if (application.isCommon() || application.getCustomerId() == userCustomerId) {
            if (!user.isAllConfigAvailable()) {
                this.mapper.removeApplicationVersionConfigurationsForLimitedUser(user.getId(), applicationVersionId);
            } else {
                this.mapper.removeApplicationVersionConfigurationsById(userCustomerId, applicationVersionId);
            }
        } else {
            throw SecurityException.onApplicationAccessViolation(application);
        }
    }

    public void insertApplicationVersionConfigurations(Integer applicationVersionId, List<ApplicationVersionConfigurationLink> configurations) {
        if (configurations != null && !configurations.isEmpty()) {
            final ApplicationVersion applicationVersion = findApplicationVersionById(applicationVersionId);
            final Application application = this.mapper.findById(applicationVersion.getApplicationId());
            final int userCustomerId = SecurityContext.get().getCurrentUser().get().getCustomerId();

            if (application.isCommon() || application.getCustomerId() == userCustomerId) {
                this.mapper.insertApplicationVersionConfigurations(application.getId(), applicationVersionId, configurations);
            } else {
                throw SecurityException.onApplicationAccessViolation(application);
            }

        }
    }

//    public void removeApplicationConfigurationsById(Integer applicationId) {
//        updateLinkedData(
//                applicationId,
//                this::findById,
//                app -> this.mapper.removeApplicationConfigurationsById(
//                        SecurityContext.get().getCurrentUser().get().getCustomerId(), app.getId()
//                ),
//                SecurityException::onApplicationAccessViolation
//        );
//    }

    public void insertApplicationConfigurations(Integer applicationId, List<ApplicationConfigurationLink> configurations) {
        if (configurations != null && !configurations.isEmpty()) {
            updateLinkedData(
                    applicationId,
                    this::findById,
                    app -> this.mapper.insertApplicationConfigurations(app.getId(), app.getLatestVersion(), configurations),
                    SecurityException::onApplicationAccessViolation
            );
        }
    }

    public List<Application> findByPackageIdAndVersion(String pkg, String version) {
        return getList(customerId -> this.mapper.findByPackageIdAndVersion(customerId, pkg, version));
    }

    public List<Application> findByPackageIdAndNewerVersion(String pkg, String version) {
        return getList(customerId -> this.mapper.findByPackageIdAndNewerVersion(customerId, pkg, version));
    }

    public List<Application> findByPackageId(String pkg) {
        return getList(customerId -> this.mapper.findByPackageId(customerId, pkg));
    }

    public List<Application> findByName(String name) {
        return getList(customerId -> this.mapper.findByName(customerId, name));
    }

    public Application findById(int id) {
        return this.mapper.findById(id);
    }

    public Application getApplicationById(int id) {
        Application app = this.mapper.findById(id);
        if (app == null || app.isCommonApplication() || SecurityContext.get().isSuperAdmin()) {
            return app;
        }
        return SecurityContext.get().getCurrentCustomerId()
                .filter(customerId -> customerId.equals(app.getCustomerId()))
                .map(customerId -> app)
                .orElseThrow(() -> SecurityException.onApplicationAccessViolation(app));
    }

    public ApplicationVersion findApplicationVersionById(int id) {
        return this.mapper.findVersionById(id);
    }

    public ApplicationVersion findApplicationVersion(String pkg, String version) {
        return SecurityContext.get()
                .getCurrentUser()
                .map(u -> this.mapper.findApplicationVersion(u.getCustomerId(), pkg, version))
                .orElse(null);
    }

    public ApplicationVersion findApplicationVersionByCode(String pkg, int versionCode) {
        return SecurityContext.get()
                .getCurrentUser()
                .map(u -> this.mapper.findApplicationVersionByCode(u.getCustomerId(), pkg, versionCode))
                .orElse(null);
    }

    public List<Application> getAllAdminApplications() {
        if (SecurityContext.get().isSuperAdmin()) {
            return this.mapper.getAllAdminApplications();
        } else {
            throw SecurityException.onAdminDataAccessViolation("get all applications");
        }
    }

    /**
     * <p>Gets the application categories (common for all customers).</p>
     */
    public List<ApplicationCategory> getApplicationCategories() {
        return this.mapper.getApplicationCategories();
    }

    public List<Application> getAllAdminApplicationsByValue(String value) {
        if (SecurityContext.get().isSuperAdmin()) {
            return getList(customerId -> this.mapper.getAllAdminApplicationsByValue("%" + value + "%"));
        } else {
            throw SecurityException.onAdminDataAccessViolation("get all applications");
        }
    }

    public void turnApplicationIntoCommon_Transaction(Integer id, Map<File, File> filesToCopyCollector) {
        eventService.fireConfigurationUpdates(convertToCommon(id, filesToCopyCollector));
    }

    @Transactional
    protected Set<Integer> convertToCommon(Integer id, Map<File, File> filesToCopyCollector) {
        Application application = this.mapper.findById(id);
        if (application != null) {
            if (!application.isCommonApplication()) {
                final int currentUserCustomerId = SecurityContext.get().getCurrentUser().get().getCustomerId();
                final Customer newAppCustomer = customerDAO.findById(currentUserCustomerId);

                // Create new common application record
                // Notice: all applications belonging to a super-admin are considered as common (or shared)
                final Application newCommonApplication = new Application();
                newCommonApplication.setPkg(application.getPkg());
                newCommonApplication.setName(application.getName());
                newCommonApplication.setType(application.getType());
                newCommonApplication.setShowIcon(application.getShowIcon());
                newCommonApplication.setUseKiosk(application.getUseKiosk());
                newCommonApplication.setSystem(application.isSystem());
                newCommonApplication.setCategoryId(application.getCategoryId());
                newCommonApplication.setCustomerId(newAppCustomer.getId());
                newCommonApplication.setLatestVersion(null);

                this.mapper.insertApplication(newCommonApplication);
                final Integer newAppId = newCommonApplication.getId();

                // Find all applications among all customers which have the same package ID and build the list of
                // all possible version for target application
                final List<Application> candidateApplications = mapper.findAllByPackageId(application.getPkg());
                final List<Application> affectedApplications = new ArrayList<>();
                final Map<Integer, Customer> affectedCustomers = new HashMap<>();
                final List<ApplicationVersion> affectedAppVersions = new ArrayList<>();
                Map<String, ApplicationVersion> candidateApplicationVersions = new HashMap<>();
                candidateApplications.forEach(app -> {
                    final List<ApplicationVersion> applicationVersions = this.mapper.getApplicationVersions(app.getId());
                    applicationVersions.forEach(ver -> {
                        final String normalizedVersion = ApplicationUtil.normalizeVersion(ver.getVersion());
                        if (!candidateApplicationVersions.containsKey(normalizedVersion)) {
                            candidateApplicationVersions.put(normalizedVersion, ver);
                        } else {
                            log.debug("Will use following substitution for application versions when turning application {} to common: {} -> {}",
                                    application.getPkg(), ver, candidateApplicationVersions.get(normalizedVersion));
                        }

                        affectedAppVersions.add(ver);
                    });

                    affectedApplications.add(app);
                    affectedCustomers.put(app.getId(), customerDAO.findById(app.getCustomerId()));
                });

                // Re-create the collected application versions and link them to new application. At the same time
                // collect the files to copy to master-customer account
                final Map<String, Integer> versionIdMapping = new HashMap<>();
                candidateApplicationVersions.forEach((normalizedVersionText, appVersionObject) -> {
                    final String newUrl = translateAppVersionUrl(
                            appVersionObject,
                            affectedCustomers.get(appVersionObject.getApplicationId()),
                            newAppCustomer,
                            filesToCopyCollector
                    );

                    ApplicationVersion newAppVersion = new ApplicationVersion();
                    newAppVersion.setApplicationId(newAppId);
                    newAppVersion.setVersion(appVersionObject.getVersion());
                    newAppVersion.setUrl(newUrl);

                    this.mapper.insertApplicationVersion(newAppVersion);

                    versionIdMapping.put(normalizedVersionText, newAppVersion.getId());
                });

                // Replace the references to existing applications and application versions to new one
                affectedAppVersions.forEach(appVer -> {
                    final String normalizedVersionText = ApplicationUtil.normalizeVersion(appVer.getVersion());
                    final Integer newAppVersionId = versionIdMapping.get(normalizedVersionText);

                    mapper.changeConfigurationsApplication(appVer.getApplicationId(), appVer.getId(), newAppId, newAppVersionId);
                    mapper.changeConfigurationsMainApplication(appVer.getId(), newAppVersionId);
                    mapper.changeConfigurationsContentApplication(appVer.getId(), newAppVersionId);

                });

                // Remove migrated applications
                affectedApplications.forEach(app -> {
                    mapper.removeApplicationById(app.getId());
                });

                // Evaluate the most recent version for new common app
                this.mapper.recalculateLatestVersion(newCommonApplication.getId());
                return new LinkedHashSet<>(mapper.findConfigurationIdsUsingApplication(newAppId));
            }
        }
        return Set.of();
    }

    public void turnApplicationIntoCommon(Integer id) {
        if (SecurityContext.get().isSuperAdmin()) {
            final Map<File, File> filesToCopy = new HashMap<>();

            turnApplicationIntoCommon_Transaction(id, filesToCopy);

            // Move the files from affected versions
            filesToCopy.forEach((currentAppFile, newAppFile) -> {
                if (newAppFile.exists()) {
                    log.warn("Skip copying file: {} -> {} since the target file already exists",
                            currentAppFile.getAbsolutePath(), newAppFile.getAbsolutePath());
                } else if (!currentAppFile.exists()) {
                    log.warn("Skip copying file: {} -> {} since the source file does not exist",
                            currentAppFile.getAbsolutePath(), newAppFile.getAbsolutePath());
                } else if (!currentAppFile.isFile()) {
                    log.warn("Skip copying file: {} -> {} since the source file is not a regular file",
                            currentAppFile.getAbsolutePath(), newAppFile.getAbsolutePath());
                } else {
                    log.debug("Copying file: {} -> {}...", currentAppFile.getAbsolutePath(), newAppFile.getAbsolutePath());
                    try {
                        Path newAppFileDir = newAppFile.toPath().getParent();
                        newAppFileDir = Files.createDirectories(newAppFileDir);
                        if (!Files.exists(newAppFileDir)) {
                            log.error("Couldn't create a directory '{}' in files area for Master-customer account",
                                    newAppFileDir.toAbsolutePath());
                        } else {
                            Files.copy(currentAppFile.toPath(), newAppFile.toPath());
                            deleteAppFile(currentAppFile);
                        }
                    } catch (IOException e) {
                        log.error("Failed to copy file: {} -> {} due to unexpected error. The process continues.",
                                currentAppFile.getAbsolutePath(), newAppFile.getAbsolutePath());
                    }
                }
            });
        } else {
            throw SecurityException.onAdminDataAccessViolation("turn application into common");
        }
    }

    private void deleteAppFile(File appFile) {
        final boolean deleted = appFile.delete();
        if (deleted) {
            log.info("Deleted the file {} when turning application to common",
                    appFile.getAbsolutePath());
        } else {
            log.error("Failed to delete the file {} when turning application to common",
                    appFile.getAbsolutePath());
        }
    }

    /**
     * <p>Gets the list of versions for specified application.</p>
     *
     * @param id an ID of an application to get versions for.
     * @return a list of versions for requested application.
     */
    public List<ApplicationVersion> getApplicationVersions(Integer id) {
        return SecurityContext.get().getCurrentUser()
                .map(currentUser -> {
                    Application dbApplication = this.mapper.findById(id);
                    if (dbApplication != null) {
                        if (dbApplication.getCustomerId() == currentUser.getCustomerId() || dbApplication.isCommonApplication()) {
                            return this.mapper.getApplicationVersions(id);
                        }
                    }

                    throw SecurityException.onApplicationAccessViolation(id);
                })
                .orElseThrow(SecurityException::onAnonymousAccess);


    }

    /**
     * <p>Sets the total size of locally stored files of all versions for each application.</p>
     * <p>Only files in the current customer's directory are counted.</p>
     *
     * @param applications a list of applications to update.
     */
    public void setApplicationSizes(List<Application> applications) {
        SecurityContext.get().getCurrentCustomerId().ifPresent(customerId -> {
            final Customer customer = customerDAO.findById(customerId);
            final Map<Integer, Set<String>> appUrls = new HashMap<>();
            for (ApplicationVersion version : this.mapper.getCustomerApplicationVersionUrls(customerId)) {
                appUrls.computeIfAbsent(version.getApplicationId(), k -> new HashSet<>()).addAll(getVersionUrls(version));
            }
            for (Application application : applications) {
                application.setSize(getLocalFilesSize(customer, appUrls.getOrDefault(application.getId(), Set.of())));
            }
        });
    }

    /**
     * <p>Sets the size of locally stored files for each application version.</p>
     * <p>Only files in the current customer's directory are counted.</p>
     *
     * @param versions a list of application versions to update.
     */
    public void setApplicationVersionSizes(List<ApplicationVersion> versions) {
        SecurityContext.get().getCurrentCustomerId().ifPresent(customerId -> {
            final Customer customer = customerDAO.findById(customerId);
            for (ApplicationVersion version : versions) {
                version.setSize(getLocalFilesSize(customer, getVersionUrls(version)));
            }
        });
    }

    /**
     * <p>Gets the names of APK/XAPK files in the top level of the customer's files directory
     * which are not referenced by the customer's application versions, configuration launcher URLs,
     * external files or files linked to configurations.</p>
     *
     * @param customer a customer owning the files.
     * @return a sorted list of orphaned file names.
     */
    public List<String> getOrphanedFiles(Customer customer) {
        final String customerDir = customer.getFilesDir();
        final File root = customerDir != null && !customerDir.isEmpty()
                ? Path.of(filesDirectory, customerDir).toFile()
                : Path.of(filesDirectory).toFile();

        final Set<String> urls = new HashSet<>();
        for (ApplicationVersion version : this.mapper.getCustomerApplicationVersionUrls(customer.getId())) {
            urls.addAll(getVersionUrls(version));
        }
        urls.addAll(this.mapper.getCustomerFreeTextUrls(customer.getId()));

        final Set<String> usedFiles = new HashSet<>(this.mapper.getCustomerConfigurationFilePaths(customer.getId()));
        for (String url : urls) {
            // Some stored URLs contain duplicated slashes, collapse them (except in the protocol part)
            final String normalizedUrl = normalizeFileUrl(url);
            final String path = FileUtil.translateURLToLocalFilePath(customer, normalizedUrl, baseUrl);
            if (path != null && new File(root, path).isFile()) {
                usedFiles.add(path);
            }
        }

        final File[] files = root.listFiles(file -> {
            final String name = file.getName().toLowerCase();
            return file.isFile() && (name.endsWith(".apk") || name.endsWith(".xapk"));
        });
        if (files == null) {
            return new ArrayList<>();
        }
        return Arrays.stream(files)
                .map(File::getName)
                .filter(name -> !usedFiles.contains(name))
                .sorted()
                .collect(Collectors.toList());
    }

    /**
     * <p>Gets non-empty file URLs of the version (universal, armeabi-v7a and arm64-v8a).</p>
     *
     * @param version an application version.
     * @return a set of unique file URLs.
     */
    // Older uploads sometimes have a doubled slash before the filename.
    private static String normalizeFileUrl(String url) {
        return url.trim().replaceAll("(?<!:)/{2,}", "/");
    }

    private Set<String> getVersionUrls(ApplicationVersion version) {
        final Set<String> urls = new HashSet<>();
        for (String url : new String[] {version.getUrl(), version.getUrlArmeabi(), version.getUrlArm64()}) {
            if (url != null && !url.trim().isEmpty()) {
                urls.add(normalizeFileUrl(url));
            }
        }
        return urls;
    }

    /**
     * <p>Calculates the total size of files stored on this server in the customer's directory.</p>
     * <p>External URLs and missing files are counted as 0.</p>
     *
     * @param customer a customer owning the files.
     * @param urls a set of file URLs.
     * @return a total size in bytes.
     */
    private long getLocalFilesSize(Customer customer, Set<String> urls) {
        long size = 0;
        for (String url : urls) {
            final String path = FileUtil.translateURLToLocalFilePath(customer, url, baseUrl);
            if (path != null) {
                final String customerDir = customer.getFilesDir();
                final File file = customerDir != null && !customerDir.isEmpty()
                        ? Path.of(filesDirectory, customerDir, path).toFile()
                        : Path.of(filesDirectory, path).toFile();
                size += file.length();
            }
        }
        return size;
    }

    /**
     * <p>Removes the application version referenced by the specified ID.</p>
     *
     * @param id an ID of an application to delete.
     * @return an URL for the deleted application version.
     * @throws SecurityException if current user is not granted a permission to delete the specified application.
     */
    private record VersionRemovalResult(String url, Set<Integer> affectedConfigIds) {}

    private record VersionInsertResult(int versionId, Set<Integer> affectedConfigIds) {}

    public String removeApplicationVersionById(@NotNull Integer id) {
        VersionRemovalResult result = removeApplicationVersionRecord(id);
        eventService.fireConfigurationUpdates(result.affectedConfigIds());
        return result.url();
    }

    @Transactional
    protected VersionRemovalResult removeApplicationVersionRecord(@NotNull Integer id) {
        ApplicationVersion dbApplicationVersion = this.mapper.findVersionById(id);
        if (dbApplicationVersion != null) {
            if (dbApplicationVersion.isDeletionProhibited()) {
                throw SecurityException.onApplicationVersionAccessViolation(id);
            }

            if (dbApplicationVersion.isCommonApplication()) {
                if (!SecurityContext.get().isSuperAdmin()) {
                    throw SecurityException.onAdminDataAccessViolation("delete common application version");
                }
            }

            final Application dbApplication = this.mapper.findById(dbApplicationVersion.getApplicationId());
            // A version of another customer's application can't be deleted (common apps are checked above,
            // super-admin excepted as in AbstractDAO.updateRecord)
            if (!dbApplicationVersion.isCommonApplication() &&
                    SecurityContext.get().getCurrentUser()
                            .map(u -> !u.isSuperAdmin() &&
                                    (dbApplication == null || dbApplication.getCustomerId() != u.getCustomerId()))
                            .orElse(true)) {
                throw SecurityException.onApplicationVersionAccessViolation(id);
            }
            if (this.mapper.isApplicationVersionUsedInConfigurationApplications(id)) {
                throw new ApplicationReferenceExistsException(id, "configurations");
            }

            final Set<Integer> affected = new LinkedHashSet<>();
            boolean usedAsMain = this.mapper.isApplicationVersionUsedAsMainApp(id);
            boolean usedAsContent = this.mapper.isApplicationVersionUsedAsContentApp(id);
            if (usedAsMain || usedAsContent) {
                // Scope the replacement lookup and the rebind to the application's owning
                // customer, so deleting a per-customer version can never repoint another tenant's
                // configurations. A common application is super-admin-only (checked above) and is
                // intentionally shared across tenants, so its rebind stays cross-tenant (unscoped).
                final int appCustomerId = dbApplication.getCustomerId();
                final boolean shared = dbApplication.isCommonApplication();
                Integer replacementVersionId =
                        this.mapper.findReplacementVersionId(dbApplication.getId(), id, appCustomerId);
                if (replacementVersionId == null) {
                    throw new ApplicationReferenceExistsException(id, "configurations");
                }
                affected.addAll(this.mapper.findConfigurationIdsUsingVersion(id));
                if (usedAsMain) {
                    if (shared) {
                        this.mapper.changeConfigurationsMainApplication(id, replacementVersionId);
                    } else {
                        this.mapper.changeConfigurationsMainApplicationForCustomer(
                                id, replacementVersionId, appCustomerId);
                    }
                }
                if (usedAsContent) {
                    if (shared) {
                        this.mapper.changeConfigurationsContentApplication(id, replacementVersionId);
                    } else {
                        this.mapper.changeConfigurationsContentApplicationForCustomer(
                                id, replacementVersionId, appCustomerId);
                    }
                }

                // Safety net: the rebind above is customer-scoped for per-customer apps, so a stray
                // cross-tenant reference (only possible from pre-existing bad data the app never
                // creates) would survive it. Re-check globally and abort with the domain exception
                // rather than letting the delete below fail with a raw FK violation.
                if (this.mapper.isApplicationVersionUsedAsMainApp(id)
                        || this.mapper.isApplicationVersionUsedAsContentApp(id)) {
                    throw new ApplicationReferenceExistsException(id, "configurations");
                }
            }

            this.mapper.removeApplicationVersionById(id);

            // Recalculate latest version for application if necessary
            if (dbApplication.getLatestVersion() != null && dbApplication.getLatestVersion().equals(id)) {
                this.mapper.recalculateLatestVersion(dbApplication.getId());
                final Application application = this.mapper.findById(dbApplication.getId());
                if (application.getLatestVersion() != null) {
                    affected.addAll(this.mapper.findAutoUpdateConfigurationIdsForApplication(dbApplication.getId()));
                    final ApplicationVersion latestVersion = this.mapper.findVersionById(application.getLatestVersion());
                    doAutoUpdateToApplicationVersion(latestVersion);
                }
            }

            return new VersionRemovalResult(dbApplicationVersion.getUrl(), affected);
        }

        return new VersionRemovalResult(null, Set.of());
    }

    /**
     * <p>Removes the application version referenced by the specified ID and deletes the associated APK-file from local
     * file system.</p>
     *
     * @param id an ID of an application to delete.
     * @throws SecurityException if current user is not granted a permission to delete the specified application.
     */
    public void removeApplicationVersionByIdWithAPKFile(@NotNull Integer id) {
        final ApplicationVersion version = findApplicationVersionById(id);
        if (version == null) {
            log.warn("Failed to remove version id " + id + ": not found");
            return;
        }
        final Application ownerApp = this.mapper.findById(version.getApplicationId());
        final Integer customerId = ownerApp != null
                ? ownerApp.getCustomerId()
                : SecurityContext.get().getCurrentCustomerId().orElse(null);

        this.removeApplicationVersionById(id);
        if (customerId != null) {
            final Customer customer = customerDAO.findById(customerId);
            removeUnusedApks(customer, List.of(version));
        }
    }

    /**
     * <p>Creates new application version record in DB.</p>
     *
     * @param applicationVersion an application version record to be created.
     * @throws DuplicateApplicationException if another application record with same package ID and version already
     *         exists either for current or master customer account.
     * @throws CommonAppAccessException if target application is common and current user is not a super-admin.
     */
    public int insertApplicationVersion(ApplicationVersion applicationVersion) {
        log.debug("Entering #insertApplicationVersion: application = {}", applicationVersion);

        final Application existingApplication = findById(applicationVersion.getApplicationId());
        if (existingApplication == null) {
            throw new DAOException("The requested application does not exist: #" + applicationVersion.getApplicationId());
        }

        if (existingApplication.isCommonApplication()) {
            if (!SecurityContext.get().isSuperAdmin()) {
                throw new CommonAppAccessException(
                        existingApplication.getPkg(), SecurityContext.get().getCurrentCustomerId().get()
                );
            }
        } else if (!SecurityContext.get().isSuperAdmin() &&
                SecurityContext.get().getCurrentCustomerId()
                        .map(customerId -> customerId != existingApplication.getCustomerId())
                        .orElse(true)) {
            throw SecurityException.onApplicationAccessViolation(existingApplication);
        }

        // If an APK-file was set for new app then validate it before moving into the owning customer's Files area
        final String filePath = applicationVersion.getFilePath();
        final VersionInsertResult result;
        if (filePath != null && !filePath.trim().isEmpty()) {
            if (!FileUtil.isUploadedTmpFile(filePath, System.getProperty("java.io.tmpdir"))) {
                log.error("Rejecting application version APK outside temp directory: {}", filePath);
                throw new DAOException("Invalid uploaded .apk-file path");
            }
            final APKFileDetails apkFileDetails = this.apkFileAnalyzer.analyzeFile(filePath);
            if (!existingApplication.getPkg().equals(apkFileDetails.getPkg())) {
                throw new ApplicationVersionPackageMismatchException(apkFileDetails.getPkg(), existingApplication.getPkg());
            }

            Customer customer = customerDAO.findById(existingApplication.getCustomerId());
            File destination = FileUtil.resolveCustomerFile(customer, filesDirectory, FileUtil.getNameFromTmpPath(filePath));
            if (destination == null) {
                throw new DAOException("Could not move the uploaded .apk-file");
            }
            if (FileUtil.isReservedFileName(destination.getPath())) {
                throw new java.lang.SecurityException("Reserved file name: " + destination.getName());
            }
            if (applicationVersion.getUrl() == null || applicationVersion.getUrl().trim().isEmpty()) {
                String url = FileUtil.createFileUrl(this.baseUrl, customer.getFilesDir(), destination.getName());
                // The admin may override automatic architecture selection.
                if (StringUtil.isEmpty(applicationVersion.getArch())) {
                    applicationVersion.setSplit(false);
                    applicationVersion.setUrl(url);
                } else if (applicationVersion.getArch().equals(Application.ARCH_ARMEABI)) {
                    applicationVersion.setSplit(true);
                    applicationVersion.setUrlArmeabi(url);
                } else if (applicationVersion.getArch().equals(Application.ARCH_ARM64)) {
                    applicationVersion.setSplit(true);
                    applicationVersion.setUrlArm64(url);
                }
            }
            applicationVersion.setVersion(apkFileDetails.getVersion());
            // Hold the destination through commit or file restoration so rollback cannot undo a later upload.
            Path target = destination.toPath();
            Lock lock = apkLocks.get(target);
            lock.lock();
            try {
                result = installVersionApk(existingApplication, applicationVersion, target);
            } finally {
                lock.unlock();
            }
        } else {
            result = insertApplicationVersionRecord(existingApplication, applicationVersion);
        }
        eventService.fireConfigurationUpdates(result.affectedConfigIds());
        return result.versionId();
    }

    private VersionInsertResult installVersionApk(Application app, ApplicationVersion version, Path target) {
        Path backup = null;
        Path staged = null;
        try {
            Files.createDirectories(target.getParent());
            staged = Files.createTempFile(target.getParent(), ".upload-", ".tmp");
            Files.move(Path.of(version.getFilePath()), staged, StandardCopyOption.REPLACE_EXISTING);
            if (Files.isRegularFile(target)) {
                backup = Files.createTempFile(target.getParent(), ".previous-", ".tmp");
                Files.copy(target, backup, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
                Files.move(staged, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } else {
                Files.move(staged, target);
            }
            try {
                return insertApplicationVersionRecord(app, version);
            } catch (RuntimeException | Error failure) {
                try {
                    if (backup == null) {
                        Files.deleteIfExists(target);
                    } else {
                        Files.move(backup, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                    }
                } catch (IOException restoreFailure) {
                    log.error("Could not roll back APK for application {}; retained backup: {}", app.getId(), backup);
                    backup = null;
                    failure.addSuppressed(restoreFailure);
                }
                throw failure;
            }
        } catch (IOException e) {
            log.error("Could not install APK for application {}", app.getId(), e);
            throw new DAOException("Could not move the uploaded .apk-file");
        } finally {
            if (staged != null) {
                try {
                    Files.deleteIfExists(staged);
                } catch (IOException e) {
                    log.warn("Could not clean up staged APK for application {}", app.getId(), e);
                }
            }
            if (backup != null) {
                try {
                    Files.deleteIfExists(backup);
                } catch (IOException e) {
                    log.warn("Could not clean up backup APK for application {}", app.getId(), e);
                }
            }
        }
    }

    @Transactional
    protected VersionInsertResult insertApplicationVersionRecord(Application existingApplication, ApplicationVersion applicationVersion) {
//        guardDowngradeAppVersion(existingApplication, applicationVersion);

        // The user may wish to add the same application and version when he moves
        // the application from h-mdm.com to his own server
        final Set<Integer> affected = new LinkedHashSet<>();
        int duplicateVersionId = getDuplicateAppVersion(existingApplication, applicationVersion);
        if (duplicateVersionId > 0) {
            applicationVersion.setId(duplicateVersionId);
            ApplicationVersion existingVersion = this.mapper.findVersionById(duplicateVersionId);
            // If a user added APK for another architecture, keep previous architecture
            if (applicationVersion.isSplit()) {
                if (StringUtil.isEmpty(applicationVersion.getUrlArmeabi())) {
                    applicationVersion.setUrlArmeabi(existingVersion.getUrlArmeabi());
                }
                if (StringUtil.isEmpty(applicationVersion.getUrlArm64())) {
                    applicationVersion.setUrlArm64(existingVersion.getUrlArm64());
                }
            }
            affected.addAll(this.mapper.findConfigurationIdsUsingVersion(duplicateVersionId));
            this.mapper.updateApplicationVersion(applicationVersion);
        } else {
            this.mapper.insertApplicationVersion(applicationVersion);
            this.mapper.recalculateLatestVersion(existingApplication.getId());
        }

        // Auto update the configurations if the created application version becomes the latest version for application
        final Application refreshedExistingApplication = findById(applicationVersion.getApplicationId());
        final Integer latestVersionId = refreshedExistingApplication.getLatestVersion();
        if (latestVersionId != null && latestVersionId.equals(applicationVersion.getId())) {
            affected.addAll(this.mapper.findAutoUpdateConfigurationIdsForApplication(existingApplication.getId()));
            doAutoUpdateToApplicationVersion(applicationVersion);
        }

        return new VersionInsertResult(applicationVersion.getId(), affected);
    }

    private String translateAppVersionUrl(ApplicationVersion appVersion,
                                          Customer appCustomer,
                                          Customer newAppCustomer,
                                          Map<File, File> fileToCopyCollector) {
        // Update application URL and link it to new customer and copy application file to master
        // customer
        final String currentApplicationUrl = appVersion.getUrl();
        if (currentApplicationUrl != null) {
            // Here customer.getFilesDir() is not supposed to be empty because
            // this method works in a multi-tenant mode only
            final String currentCustomerFileDirUrlPart = "/" + appCustomer.getFilesDir() + "/";
            int pos = currentApplicationUrl.indexOf(currentCustomerFileDirUrlPart);
            if (pos >= 0) {

                final String relativeFilePath = currentApplicationUrl.substring(pos + 1);
                // #30611: don't move files from outside of the customer's directory
                if (FileUtil.hasParentSegment(relativeFilePath)) {
                    log.warn("Unsafe application URL: {}", currentApplicationUrl);
                    return null;
                }
                final File newCustomerFilesBaseDir = new File(this.filesDirectory, newAppCustomer.getFilesDir());

                final File currentAppFile = new File(this.filesDirectory, relativeFilePath);
                final File newAppFile = new File(newCustomerFilesBaseDir, relativeFilePath);

                fileToCopyCollector.put(currentAppFile, newAppFile);

                return this.baseUrl + "/files/" + newAppCustomer.getFilesDir() + "/" + relativeFilePath;
            } else {
                log.warn("Invalid application URL does not contain the base directory for customer files: {}" ,
                        currentApplicationUrl);
            }
        }

        return null;
    }

    /**
     * <p>Updates the configurations which have the AUTO-UPDATE flag set to true to refer to newly added application
     * version.</p>
     * <p>This method is deprecated because it uses autoUpdate parameter in configurations which is always false.</p>
     *
     * @param newApplicationVersion a new application version to update the configuration references to.
     */
    private void doAutoUpdateToApplicationVersion( ApplicationVersion newApplicationVersion) {
        int autoUpdatedConfigAppsCount  = this.mapper.autoUpdateConfigurationsApplication(
                newApplicationVersion.getApplicationId(), newApplicationVersion.getId()
        );
        int autoUpdatedMainAppsCount = this.mapper.autoUpdateConfigurationsMainApplication(
                newApplicationVersion.getApplicationId(), newApplicationVersion.getId()
        );
        int autoUpdatedContentAppsCount = this.mapper.autoUpdateConfigurationsContentApplication(
                newApplicationVersion.getApplicationId(), newApplicationVersion.getId()
        );

        log.debug("Auto-updated {} application links for configurations", autoUpdatedConfigAppsCount);
        log.debug("Auto-updated main application for {} configurations", autoUpdatedMainAppsCount);
        log.debug("Auto-updated content application for {} configurations", autoUpdatedContentAppsCount);
    }

    /**
     * <p>Gets the lookup list of applications matching the package ID with specified filter.</p>
     *
     * @param filter a filter to be used for filtering the records.
     * @param resultsCount a maximum number of items to be included to list.
     * @return a response with list of applications matching the specified filter.
     */
    public List<LookupItem> getApplicationPkgLookup(String filter, int resultsCount) {
        String searchFilter = '%' + filter.trim() + '%';
        return SecurityContext.get().getCurrentUser()
                .map(u -> this.mapper.findMatchingApplicationPackages(u.getCustomerId(), searchFilter, resultsCount))
                .orElse(new ArrayList<>());
    }

    /**
     * <p>Locates the applications other than specified one which have the same package ID.</p>
     *
     * @param application an application to be validated.
     * @return a list of existing applications with same package ID as set for validated one.
     */
    public List<Application> getApplicationsForPackageID(Application application) {
        if (application.getPkg() != null) {
            final List<Application> dbApps = findByPackageId(application.getPkg())
                    .stream()
                    .filter(dbApp -> !dbApp.getId().equals(application.getId()))
                    .collect(Collectors.toList());
            return dbApps;
        }

        return new ArrayList<>();
    }

    /**
     * <p>Locates the applications other than specified one which have the same name.</p>
     *
     * @param application an application to be validated.
     * @return a list of existing applications with same name as set for validated one.
     */
    public List<Application> getApplicationsForName(Application application) {
        if (application.getName() != null) {
            final List<Application> dbApps = findByName(application.getName())
                    .stream()
                    .filter(dbApp -> !dbApp.getId().equals(application.getId()))
                    .collect(Collectors.toList());
            return dbApps;
        }

        return new ArrayList<>();
    }

    public boolean isFileUsed(Customer customer, String fileDirPath, String fileName) {
        final String appFileUrl;
        if (fileDirPath == null || fileDirPath.trim().isEmpty()) {
            appFileUrl = FileUtil.createFileUrl(this.baseUrl, customer.getFilesDir(), fileName);
        } else {
            appFileUrl = FileUtil.createFileUrl(this.baseUrl, customer.getFilesDir(), fileDirPath.replace('\\', '/') + fileName);
        }

        final boolean used = this.mapper.countAllApplicationsByUrl(customer.getId(), appFileUrl) > 0;

        return used;
    }

    public List<String> getUsingApps(Customer customer, String fileDirPath, String fileName) {
        final String appFileUrl;
        if (fileDirPath == null || fileDirPath.trim().isEmpty()) {
            appFileUrl = FileUtil.createFileUrl(this.baseUrl, customer.getFilesDir(), fileName);
        } else {
            appFileUrl = FileUtil.createFileUrl(this.baseUrl, customer.getFilesDir(), fileDirPath.replace('\\', '/') + fileName);
        }

        return this.mapper.getUsingApps(customer.getId(), appFileUrl);
    }

    public boolean isMainApp(String url) {
        List<Long> mainApps = mapper.getMainAppWithUrl(url);
        return mainApps.size() > 0;
    }
}
