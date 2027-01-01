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

package com.hmdm.plugins.devicelog.persistence.postgres.dao;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.hmdm.persistence.AbstractDAO;
import com.hmdm.persistence.domain.Customer;
import com.hmdm.plugins.devicelog.model.DeviceLogPluginSettings;
import com.hmdm.plugins.devicelog.model.DeviceLogRule;
import com.hmdm.plugins.devicelog.persistence.DeviceLogPluginSettingsDAO;
import com.hmdm.plugins.devicelog.persistence.postgres.dao.domain.PostgresDeviceLogPluginSettings;
import com.hmdm.plugins.devicelog.persistence.postgres.dao.domain.PostgresDeviceLogRule;
import com.hmdm.plugins.devicelog.persistence.postgres.dao.mapper.PostgresDeviceLogMapper;
import com.hmdm.rest.json.LookupItem;
import com.hmdm.persistence.ApplicationDAO;
import com.hmdm.persistence.ConfigurationDAO;
import com.hmdm.persistence.GroupDAO;
import com.hmdm.persistence.domain.Application;
import com.hmdm.persistence.domain.Configuration;
import com.hmdm.persistence.domain.Device;
import com.hmdm.security.SecurityContext;
import com.hmdm.security.SecurityException;
import org.mybatis.guice.transactional.Transactional;

import jakarta.validation.constraints.NotNull;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * <p>A DAO for device log plugin settings backed by the <code>Postgres</code> database.</p>
 *
 * @author isv
 */
@Singleton
public class PostgresDeviceLogPluginSettingsDAO extends AbstractDAO<PostgresDeviceLogPluginSettings>
        implements DeviceLogPluginSettingsDAO {

    private static final org.slf4j.Logger logger = org.slf4j.LoggerFactory.getLogger(PostgresDeviceLogPluginSettingsDAO.class);

    /**
     * <p>An ORM mapper for domain object type.</p>
     */
    private final PostgresDeviceLogMapper mapper;
    private final GroupDAO groupDAO;
    private final ConfigurationDAO configurationDAO;
    private final ApplicationDAO applicationDAO;

    /**
     * <p>Constructs new <code>PostgresDeviceLogPluginSettingsDAO</code> instance. This implementation does nothing.</p>
     */
    @Inject
    public PostgresDeviceLogPluginSettingsDAO(PostgresDeviceLogMapper mapper,
                                              GroupDAO groupDAO,
                                              ConfigurationDAO configurationDAO,
                                              ApplicationDAO applicationDAO) {
        this.mapper = mapper;
        this.groupDAO = groupDAO;
        this.configurationDAO = configurationDAO;
        this.applicationDAO = applicationDAO;
    }

    @Override
    @Transactional
    public DeviceLogPluginSettings getPluginSettings() {
        return getSingleRecord(customerId -> (PostgresDeviceLogPluginSettings) getPluginSettings(customerId));
    }

    @Override
    public DeviceLogPluginSettings getDefaultSettings() {
        return new PostgresDeviceLogPluginSettings();
    }

    @Override
    public DeviceLogPluginSettings getDefaultSettings(Customer customer) {
        PostgresDeviceLogPluginSettings settings = new PostgresDeviceLogPluginSettings();
        settings.setCustomerId(customer.getId());
        return settings;
    }

    @Override
    @Transactional
    public void insertPluginSettings(DeviceLogPluginSettings settings) {
        PostgresDeviceLogPluginSettings postgresSettings = (PostgresDeviceLogPluginSettings) settings;
        insertRecord(postgresSettings, s -> {
            mapper.lockSettingsCustomer(s.getCustomerId());
            var existing = mapper.findPluginSettingsByCustomerId(s.getCustomerId());
            if (existing == null) {
                mapper.insertPluginSettings(s);
            } else {
                s.setId(existing.getId());
                mapper.updatePluginSettings(s);
            }
        });
    }

    @Override
    @Transactional
    public void insertPluginSettings(DeviceLogPluginSettings settings, Customer customer) {
        PostgresDeviceLogPluginSettings postgresSettings = (PostgresDeviceLogPluginSettings) settings;
        postgresSettings.setCustomerId(customer.getId());
        mapper.lockSettingsCustomer(customer.getId());
        var existing = mapper.findPluginSettingsByCustomerId(customer.getId());
        if (existing == null) {
            this.mapper.insertPluginSettings(postgresSettings);
        } else {
            postgresSettings.setId(existing.getId());
        }
    }

    @Override
    public void updatePluginSettings(DeviceLogPluginSettings settings) {
        PostgresDeviceLogPluginSettings postgresSettings = (PostgresDeviceLogPluginSettings) settings;
        updateRecord(
                postgresSettings,
                // The stored settings are the current customer's ones
                id -> getSingleRecord(this.mapper::findPluginSettingsByCustomerId),
                this.mapper::updatePluginSettings,
                s -> SecurityException.onCustomerDataAccessViolation(s.getId(), "pluginDeviceLogSettings")
        );
    }

    @Override
    @Transactional
    public void savePluginSettingsRule(@NotNull DeviceLogRule rule) {
        saveRuleAndGetTargets(rule);
    }

    @Override
    @Transactional
    public RuleTargets saveRuleAndGetTargets(DeviceLogRule rule) {
        RuleTargets targets = validateRuleScope(rule);
        if (rule.getApplicationId() != null) {
            Application app = applicationDAO.getApplicationById(rule.getApplicationId());
            if (app == null) {
                throw SecurityException.onCustomerDataAccessViolation(rule.getApplicationId(), "application");
            }
        }
        RuleTargets previous = persistRule(getPluginSettings(), rule);
        return new RuleTargets(targets.groupId(), targets.configurationId(), targets.devices(), previous);
    }

    @Override
    @Transactional
    public void savePluginSettingsRule(@NotNull DeviceLogPluginSettings settings, @NotNull DeviceLogRule rule) {
        persistRule(settings, rule);
    }

    private RuleTargets persistRule(DeviceLogPluginSettings settings, DeviceLogRule rule) {
        RuleTargets previous = null;
        PostgresDeviceLogPluginSettings postgresSettings = (PostgresDeviceLogPluginSettings) settings;
        if (postgresSettings != null) {
            PostgresDeviceLogRule postgresRule = (PostgresDeviceLogRule) rule;

            postgresRule.setSettingId(postgresSettings.getId());

            if (postgresRule.getId() == null) {
                this.mapper.insertPluginSettingsRule(postgresRule);
            } else {
                DeviceLogRule original = getPluginSettingsRuleById(postgresRule.getId());
                if (original == null) {
                    throw SecurityException.onCustomerDataAccessViolation(postgresRule.getId(), "pluginDeviceLogRule");
                }
                previous = validateRuleScope(original);
                this.mapper.updatePluginSettingsRule(postgresRule);
            }


            this.mapper.deletePluginSettingsRuleDevices(postgresRule.getId());
            if (postgresRule.getDevices() != null && !postgresRule.getDevices().isEmpty()) {
                final List<Integer> deviceIds = postgresRule.getDevices()
                        .stream()
                        .map(LookupItem::getId)
                        .distinct()
                        .collect(Collectors.toList());
                for (int start = 0; start < deviceIds.size(); start += 500) {
                    mapper.insertPluginSettingsRuleDevices(postgresRule.getId(),
                            deviceIds.subList(start, Math.min(start + 500, deviceIds.size())));
                }
            }

        } else {
            throw new IllegalStateException("Device Log Plugin settings record is required to be created prior " +
                    "to saving the rule: " + rule);
        }
        return previous;
    }

    @Transactional
    public DeviceLogRule getPluginSettingsRuleById(int id) {
        final PostgresDeviceLogPluginSettings settings = getSingleRecord(
                () -> this.mapper.getPluginSettingsByRuleIdForAuthorization(id),
                (s) -> SecurityException.onCustomerDataAccessViolation(id, "pluginDeviceLogRule")
        );
        if (settings == null) {
            return null;
        }
        PostgresDeviceLogRule rule = mapper.getPluginSettingsRule(id);
        if (rule != null) {
            rule.setDevices(mapper.getPluginSettingsRuleDevices(id));
        }
        return rule;
    }

    @Transactional
    public void deletePluginSettingRule(int id) {
        deleteRuleAndGetTargets(id);
    }

    @Override
    @Transactional
    public RuleTargets deleteRuleAndGetTargets(int id) {
        DeviceLogRule original = getPluginSettingsRuleById(id);
        if (original == null) {
            return null;
        }
        RuleTargets targets = validateRuleScope(original);
        mapper.deletePluginSettingRule(id);
        return targets;
    }

    @Override
    public Class<? extends DeviceLogPluginSettings> getSettingsClass() {
        return PostgresDeviceLogPluginSettings.class;
    }

    @Override
    public Class<? extends DeviceLogRule> getSettingsRuleClass() {
        return PostgresDeviceLogRule.class;
    }

    private RuleTargets validateRuleScope(DeviceLogRule rule) {
        var user = SecurityContext.get().getCurrentUser().orElseThrow(SecurityException::onAnonymousAccess);
        boolean explicit = rule.getDevices() != null && !rule.getDevices().isEmpty();
        // Configuration and global rules apply even to devices outside the editor's groups.
        if ((rule.getConfigurationId() != null || (rule.getGroupId() == null && !explicit))
                && !user.isSuperAdmin() && !user.isAllDevicesAvailable()) {
            throw SecurityException.onCustomerDataAccessViolation(user.getCustomerId(), "pluginDeviceLogRule");
        }
        if (rule.getConfigurationId() != null) {
            Configuration cfg = configurationDAO.getConfigurationById(rule.getConfigurationId());
            if (cfg == null) {
                throw SecurityException.onCustomerDataAccessViolation(rule.getConfigurationId(), "configuration");
            }
        }
        if (rule.getGroupId() != null && !groupDAO.canAccessGroup(rule.getGroupId())) {
            throw SecurityException.onCustomerDataAccessViolation(rule.getGroupId(), "group");
        }
        if (!explicit) {
            return new RuleTargets(rule.getGroupId(), rule.getConfigurationId(), List.of());
        }
        Integer[] ids = rule.getDevices().stream().map(item -> {
            if (item == null || item.getId() <= 0) {
                throw SecurityException.onCustomerDataAccessViolation(0, "device");
            }
            return item.getId();
        }).distinct().toArray(Integer[]::new);
        List<Device> targets = mapper.getAccessibleRuleDevices(user.getCustomerId(), user.getId(), ids);
        if (targets.size() != ids.length) {
            throw SecurityException.onCustomerDataAccessViolation(0, "device");
        }
        return new RuleTargets(rule.getGroupId(), rule.getConfigurationId(), targets);
    }

    @Override
    @Transactional
    public DeviceLogPluginSettings getPluginSettings(int customerId) {
        PostgresDeviceLogPluginSettings settings = this.mapper.findPluginSettingsByCustomerId(customerId);
        if (settings == null) {
            if (mapper.lockSettingsCustomer(customerId) == null) return null;
            // The lock query flushes the MyBatis cache before rechecking the winning initializer.
            settings = mapper.findPluginSettingsByCustomerId(customerId);
            if (settings == null) {
                settings = new PostgresDeviceLogPluginSettings();
                settings.setCustomerId(customerId);
                var master = customerId == 1 ? null : mapper.findPluginSettingsByCustomerId(1);
                if (master != null) settings.setLogsPreservePeriod(master.getLogsPreservePeriod());
                mapper.insertPluginSettings(settings);
                if (master != null) {
                    int copied = mapper.copyPortableSettingsRules(settings.getId(), customerId);
                    long total = master.getRules().stream().filter(r -> r.getIdentifier() != null).count();
                    if (total > copied) logger.info("Skipped {} non-portable Device Log rules for customer {}", total - copied, customerId);
                }
                settings = mapper.findPluginSettingsByCustomerId(customerId);
            }
        }
        if (settings != null && settings.getRules() != null && settings.getRules().size() == 1 && settings.getRules().get(0).getIdentifier() == null) {
            settings.setRules(new ArrayList<>());
        }

        return settings;
    }
}
