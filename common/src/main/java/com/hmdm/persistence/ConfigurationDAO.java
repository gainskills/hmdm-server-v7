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

import com.google.inject.Inject;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.google.inject.Singleton;
import com.hmdm.event.ConfigurationUpdatedEvent;
import com.hmdm.event.EventService;
import com.hmdm.persistence.domain.Application;
import com.hmdm.persistence.domain.ApplicationSetting;
import com.hmdm.persistence.domain.Configuration;
import com.hmdm.persistence.domain.ConfigurationFile;
import com.hmdm.persistence.mapper.ApplicationMapper;
import com.hmdm.persistence.domain.ConfigurationApplicationParameters;
import com.hmdm.persistence.mapper.ConfigurationMapper;
import com.hmdm.rest.json.LookupItem;
import com.hmdm.security.SecurityContext;
import com.hmdm.security.SecurityException;
import org.mybatis.guice.transactional.Transactional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.inject.Named;

@Singleton
public class ConfigurationDAO extends AbstractLinkedDAO<Configuration, Application> {

    private static final Logger log = LoggerFactory.getLogger(ConfigurationDAO.class);

    private final ConfigurationMapper mapper;
    private final ApplicationMapper applicationMapper;

    private final ApplicationSettingDAO applicationSettingDAO;
    private final ConfigurationFileDAO configurationFileDAO;
    private String baseUrl;
    private final EventService eventService;


    @Inject
    public ConfigurationDAO(ConfigurationMapper mapper,
                            ApplicationMapper applicationMapper,
                            ApplicationSettingDAO applicationSettingDAO,
                            ConfigurationFileDAO configurationFileDAO,
                            @Named("base.url") String baseUrl,
                            EventService eventService) {
        this.mapper = mapper;
        this.applicationMapper = applicationMapper;
        this.applicationSettingDAO = applicationSettingDAO;
        this.configurationFileDAO = configurationFileDAO;
        this.baseUrl = baseUrl;
        this.eventService = eventService;
        log.info("Base URL: " + baseUrl);
    }

    public List<Configuration> getAllConfigurations() {
        return getListWithCurrentUser(currentUser -> this.mapper.getAllConfigurations(currentUser.getCustomerId(), currentUser.getId()));
    }

    public List<Configuration> getAllConfigurationsByValue(String value) {
        return getListWithCurrentUser(currentUser ->
                this.mapper.getAllConfigurationsByValue(currentUser.getCustomerId(), "%" + value + "%", currentUser.getId()));
    }

    public Configuration getConfigurationByName(String name) {
        return getSingleRecord(customerId -> this.mapper.getConfigurationByName(customerId, name));
    }

    /**
     * <p>Gets the configurations set up by the onboarding wizard for the current user's account.</p>
     *
     * @return a mapping from the wizard option to the ID of the configuration available to the current user.
     */
    public Map<String, Integer> getWizardConfigurations() {
        return SecurityContext.get().getCurrentUser()
                .map(user -> this.mapper.getWizardConfigurations(user.getId()).stream()
                        .collect(Collectors.toMap(LookupItem::getName, LookupItem::getId)))
                .orElse(new HashMap<>());
    }

    public boolean hasConfigurationAccess(int configurationId) {
        Configuration c = getSingleRecordWithCurrentUser(currentUser ->
                this.mapper.checkConfigurationAccess(currentUser.getCustomerId(), currentUser.getId(), configurationId));
        return c != null;
    }

    @Transactional
    public void insertConfiguration(Configuration config) {
        insertRecord(config, configuration -> {
            validateConfigurationReferences(configuration);
            this.mapper.insertConfiguration(configuration);
            if (configuration.getApplications() != null && !configuration.getApplications().isEmpty()) {
                configuration.getApplications().forEach(app -> app.setRemove(app.getAction() == 2));
                this.mapper.insertConfigurationApplications(configuration.getId(), configuration.getApplications());
            }
            if (configuration.getApplicationSettings() != null && !configuration.getApplicationSettings().isEmpty()) {
                this.mapper.insertConfigurationApplicationSettings(configuration.getId(), configuration.getApplicationSettings());
            }
            if (configuration.getApplicationUsageParameters() != null && !configuration.getApplicationUsageParameters().isEmpty()) {
                this.mapper.saveConfigurationApplicationUsageParameters(configuration.getId(), configuration.getApplicationUsageParameters());
            }

            final List<ConfigurationFile> files = configuration.getFiles();
            if (files != null && !files.isEmpty()) {
                this.mapper.insertConfigurationFiles(configuration.getId(), files);
            }

            // #30336: applications run at first start
            if (configuration.getFirstStartAppIds() != null && !configuration.getFirstStartAppIds().isEmpty()) {
                this.mapper.insertFirstStartApps(configuration.getId(), configuration.getCustomerId(), configuration.getFirstStartAppIds());
            }
        });
    }

    public void updateConfiguration(Configuration config) {
        updateConfigurationRecords(config);
        eventService.fireEvent(new ConfigurationUpdatedEvent(config.getId()));
    }

    @Transactional
    protected void updateConfigurationRecords(Configuration config) {
        updateRecord(
                config,
                this.mapper::getConfigurationById,
                configuration -> {
                    validateConfigurationReferences(configuration);
                    this.mapper.updateConfiguration(configuration);
                    this.mapper.removeConfigurationApplicationsById(configuration.getId());
                    if (configuration.getApplications() != null && !configuration.getApplications().isEmpty()) {
                        configuration.getApplications().forEach(app -> app.setRemove(app.getAction() == 2));
                        this.mapper.insertConfigurationApplications(configuration.getId(), configuration.getApplications());
                    }

                    this.applicationMapper.recheckConfigurationMainApplication(configuration.getId());
                    this.applicationMapper.recheckConfigurationContentApplication(configuration.getId());
                    // #6159: When updating the configuration via configuration editor page the state of Kiosk Mode flag
                    // is specified explicitly by the submitted form value, so there is no need to re-check the state of
                    // that flag based on presence of content app in configuration
//                    this.applicationMapper.recheckConfigurationKioskModes(configuration.getCustomerId());

                    this.mapper.removeConfigurationApplicationSettingsById(configuration.getId());
                    if (configuration.getApplicationSettings() != null && !configuration.getApplicationSettings().isEmpty()) {
                        this.mapper.insertConfigurationApplicationSettings(configuration.getId(), configuration.getApplicationSettings());
                    }
                    if (configuration.getApplicationUsageParameters() != null && !configuration.getApplicationUsageParameters().isEmpty()) {
                        this.mapper.saveConfigurationApplicationUsageParameters(configuration.getId(), configuration.getApplicationUsageParameters());
                    }

                    this.mapper.removeConfigurationFilesById(configuration.getId());
                    final List<ConfigurationFile> files = configuration.getFiles();
                    if (files != null && !files.isEmpty()) {
                        files.forEach(file -> {
                            if (!file.isOverrideDevicePath()) {
                                file.setDevicePath(null);
                            }
                        });
                        this.mapper.insertConfigurationFiles(configuration.getId(), files);
                    }

                    // #30336: applications run at first start; null means the list is not changed (old API clients)
                    if (configuration.getFirstStartAppIds() != null) {
                        this.mapper.removeFirstStartApps(configuration.getId());
                        if (!configuration.getFirstStartAppIds().isEmpty()) {
                            this.mapper.insertFirstStartApps(configuration.getId(), configuration.getCustomerId(), configuration.getFirstStartAppIds());
                        }
                    }
                },
                SecurityException::onConfigurationAccessViolation
        );
    }

    /**
     * Validates that all client-supplied foreign IDs (applications, application versions, main/content apps,
     * and uploaded files) belong to the configuration's owning customer (or master customer for common apps).
     */
    private void validateConfigurationReferences(Configuration configuration) {
        final int customerId = configuration.getCustomerId();
        final Set<Integer> appIds = new LinkedHashSet<>();
        final var versionOwners = new HashMap<Integer, Integer>();
        final Set<Integer> fileIds = new LinkedHashSet<>();

        if (configuration.getMainAppId() != null) {
            if (configuration.getMainAppId() <= 0) {
                throw SecurityException.onApplicationVersionAccessViolation(0);
            }
            versionOwners.put(configuration.getMainAppId(), null);
        }
        if (configuration.getContentAppId() != null) {
            if (configuration.getContentAppId() <= 0) {
                throw SecurityException.onApplicationVersionAccessViolation(0);
            }
            versionOwners.put(configuration.getContentAppId(), null);
        }
        if (configuration.getApplications() != null) {
            for (Application app : configuration.getApplications()) {
                if (app == null || app.getId() == null || app.getId() <= 0) {
                    throw SecurityException.onApplicationAccessViolation(0);
                }
                appIds.add(app.getId());
                Integer versionId = app.getUsedVersionId() != null ? app.getUsedVersionId() : app.getLatestVersion();
                if (versionId != null) {
                    if (versionId <= 0) {
                        throw SecurityException.onApplicationVersionAccessViolation(0);
                    }
                    Integer previous = versionOwners.put(versionId, app.getId());
                    if (previous != null && !previous.equals(app.getId())) {
                        throw SecurityException.onApplicationVersionAccessViolation(versionId);
                    }
                }
            }
        }
        if (configuration.getApplicationSettings() != null) {
            for (ApplicationSetting setting : configuration.getApplicationSettings()) {
                if (setting == null || setting.getApplicationId() == null || setting.getApplicationId() <= 0) {
                    throw SecurityException.onApplicationAccessViolation(0);
                }
                appIds.add(setting.getApplicationId());
            }
        }
        if (configuration.getApplicationUsageParameters() != null) {
            for (ConfigurationApplicationParameters param : configuration.getApplicationUsageParameters()) {
                if (param == null || param.getApplicationId() <= 0) {
                    throw SecurityException.onApplicationAccessViolation(0);
                }
                appIds.add(param.getApplicationId());
            }
        }
        if (configuration.getFiles() != null) {
            for (ConfigurationFile file : configuration.getFiles()) {
                if (file == null || file.getFileId() == null || file.getFileId() <= 0) {
                    throw SecurityException.onCustomerDataAccessViolation(0, "file");
                }
                fileIds.add(file.getFileId());
            }
        }

        if (!appIds.isEmpty()
                && this.mapper.countAccessibleApplications(customerId, appIds.toArray(Integer[]::new)) != appIds.size()) {
            throw SecurityException.onCustomerDataAccessViolation(customerId, 0, "application");
        }
        if (!versionOwners.isEmpty()) {
            var versions = mapper.accessibleVersionOwners(customerId, versionOwners.keySet().toArray(Integer[]::new));
            if (versions.size() != versionOwners.size()) {
                throw SecurityException.onCustomerDataAccessViolation(customerId, 0, "applicationVersion");
            }
            for (var version : versions) {
                Integer expected = versionOwners.get(version.versionId());
                if (expected != null && expected != version.applicationId()) {
                    throw SecurityException.onApplicationVersionAccessViolation(version.versionId());
                }
            }
        }
        if (!fileIds.isEmpty()
                && this.mapper.countOwnedFiles(customerId, fileIds.toArray(Integer[]::new)) != fileIds.size()) {
            throw SecurityException.onCustomerDataAccessViolation(customerId, 0, "file");
        }
    }

    @Transactional
    public void removeConfigurationById(Integer id) {
        long count = this.mapper.countDevices(id);
        if (count > 0) {
            throw new ConfigurationReferenceExistsException(id, "devices");
        }

        updateById(
                id,
                this.mapper::getConfigurationById,
                configuration -> this.mapper.removeConfigurationById(configuration.getId()),
                SecurityException::onConfigurationAccessViolation
        );
    }

    public Map<Integer, Configuration> getDevicePageConfigurations(Integer[] ids) {
        if (ids == null || ids.length == 0) return Map.of();
        return SecurityContext.get().getCurrentUser()
                .map(user -> mapper.devicePageConfigurations(user.getCustomerId(), ids))
                .orElseGet(Map::of);
    }

    public List<Application> getConfigurationApplications(Integer id) {
        return getLinkedList(
                id,
                this.mapper::getConfigurationById,
                customerId -> this.mapper.getConfigurationApplications(customerId, id, ""),
                SecurityException::onConfigurationAccessViolation
        );
    }

    public List<Application> getPlainConfigurationApplications(Integer id) {
        return getLinkedList(
                id,
                this.mapper::getConfigurationById,
                customerId -> this.mapper.getPlainConfigurationApplications(customerId, "", id),
                SecurityException::onConfigurationAccessViolation
        );
    }

    public boolean isAppInstalledInConfiguration(String pkg, Integer configurationId) {
        return this.mapper.isAppInstalledInConfiguration(pkg, configurationId);
    }

    public Configuration getConfigurationById(Integer id) {
        return getSingleRecord(() -> this.mapper.getConfigurationById(id), SecurityException::onConfigurationAccessViolation);
    }

    @Transactional
    public Configuration getConfigurationByIdFull(Integer id) {
        final Configuration configuration = getSingleRecord(() -> this.mapper.getConfigurationById(id), SecurityException::onConfigurationAccessViolation);
        if (configuration != null) {
            final List<ApplicationSetting> appSettings = this.applicationSettingDAO.getApplicationSettingsByConfigurationId(id);
            configuration.setApplicationSettings(appSettings);

            final List<ConfigurationApplicationParameters> applicationParameters = this.mapper.getApplicationParameters(id);
            configuration.setApplicationUsageParameters(applicationParameters);

            final List<ConfigurationFile> files = this.configurationFileDAO.getConfigurationFiles(id);
            configuration.setFiles(files);

            // #30336: applications run at first start
            configuration.setFirstStartAppIds(this.mapper.getFirstStartAppIds(id));

        }

        return configuration;
    }

    /**
     * <p>Upgrades the useage of specified application by specified configuration to most recent version available for
     * application.</p>
     *
     * @param configurationId an ID of a configuration to upgrade application version for.
     * @param applicationId an ID of application to upgrade.
     */
    public void upgradeConfigurationApplication(Integer configurationId, Integer applicationId) {
        upgradeConfigurationApplicationRecord(configurationId, applicationId);
        eventService.fireEvent(new ConfigurationUpdatedEvent(configurationId));
    }

    @Transactional
    protected void upgradeConfigurationApplicationRecord(Integer configurationId, Integer applicationId) {
        updateLinkedData(configurationId,
                this.mapper::getConfigurationById,
                configuration -> {
                    this.mapper.upgradeConfigurationApplication(configuration.getId(), applicationId);
                    log.debug("Upgraded application #{} to most recent version for configuration #{}",
                            applicationId, configurationId);
                },
                SecurityException::onConfigurationAccessViolation
        );
    }

    // Moved baseUrl here from resources due to a weird Guice issue (bug?):
    // the resource singleton initializes multiple times and (for DeviceResource)
    // baseUrl is injected incorrectly (either an empty string or a wrong context parameter)
    // This is apparently due to call the constructor from a background thread
    // Nevermind, looks like injection of baseUrl in this DAO object works well!
    public String getBaseUrl() {
        return baseUrl;
    }
}
