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

package com.hmdm.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.util.concurrent.Striped;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.hmdm.persistence.domain.*;
import com.hmdm.persistence.mapper.ConfigurationFileMapper;
import com.hmdm.persistence.mapper.ConfigurationMapper;
import com.hmdm.persistence.mapper.DeviceMapper;
import com.hmdm.rest.json.DeviceConfigurationFile;
import com.hmdm.rest.json.DeviceInfo;
import org.mybatis.guice.transactional.Transactional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Lock;

@Singleton
public class DeviceStatusService {

    private static final Logger logger = LoggerFactory.getLogger(DeviceStatusService.class);
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final Striped<Lock> statusLocks = Striped.lock(64);
    private final AtomicLong configurationRevision = new AtomicLong();
    private final DeviceMapper deviceMapper;
    private final ConfigurationMapper configurationMapper;
    private final ConfigurationFileMapper configurationFileMapper;

    /**
     * <p>Constructs new <code>DeviceStatusService</code> instance. This implementation does nothing.</p>
     */
    @Inject
    public DeviceStatusService(DeviceMapper deviceMapper,
                               ConfigurationMapper configurationMapper,
                               ConfigurationFileMapper configurationFileMapper) {
        this.deviceMapper = deviceMapper;
        this.configurationMapper = configurationMapper;
        this.configurationFileMapper = configurationFileMapper;
    }

    public void invalidateConfigurationBatches() {
        configurationRevision.incrementAndGet();
    }

    /** Thread-confined to one scan page or configuration update. */
    public static final class ConfigurationBatch {
        private long revision;
        private final Map<Integer, List<Application>> apps = new HashMap<>();
        private final Map<Integer, List<ConfigurationFile>> files = new HashMap<>();
    }

    public void recalcDeviceStatuses(int deviceId) {
        recalcDeviceStatuses(deviceId, new ConfigurationBatch());
    }

    public void recalcDeviceStatuses(int deviceId, ConfigurationBatch batch) {
        // Serialize the read through commit so a scan cannot overwrite a newer live result.
        Lock lock = statusLocks.get(deviceId);
        lock.lock();
        try {
            long revision = configurationRevision.get();
            if (batch.revision != revision) {
                batch.apps.clear();
                batch.files.clear();
                batch.revision = revision;
            }
            updateStatuses(deviceId, batch);
        } finally {
            lock.unlock();
        }
    }

    @Transactional
    protected void updateStatuses(int deviceId, ConfigurationBatch batch) {
        final Device dbDevice = this.deviceMapper.getDeviceForStatus(deviceId);
        if (dbDevice != null) {
            try {
                DeviceConfigFilesStatus deviceConfigFilesStatus = DeviceConfigFilesStatus.OTHER;
                DeviceApplicationsStatus deviceApplicationsStatus = DeviceApplicationsStatus.FAILURE;

                if (dbDevice.getInfo() != null && !dbDevice.getInfo().isBlank()) {
                    DeviceInfo info = OBJECT_MAPPER.readValue(dbDevice.getInfo(), DeviceInfo.class);
                    deviceConfigFilesStatus = evaluateDeviceConfigurationFilesStatus(batch.files.computeIfAbsent(
                            dbDevice.getConfigurationId(), configurationFileMapper::getConfigurationFiles), info);
                    deviceApplicationsStatus = evaluateDeviceApplicationsStatus(batch.apps.computeIfAbsent(
                            dbDevice.getConfigurationId(), configurationMapper::getPlainConfigurationAppsOptimized), info, dbDevice);
                }

                this.deviceMapper.updateDeviceStatuses(dbDevice.getId(), deviceConfigFilesStatus, deviceApplicationsStatus);

            } catch (IOException e) {
                logger.error("Failed to parse JSON data from info property", e);
            }

        }
    }

    public static DeviceApplicationsStatus evaluateDeviceApplicationsStatus(List<Application> required, DeviceInfo info, Device device) {
        Map<String, Application> installed = new HashMap<>();
        if (info.getApplications() != null) {
            for (Application app : info.getApplications()) {
                if (app != null && app.getPkg() != null) installed.putIfAbsent(app.getPkg(), app);
            }
        }
        Application launcher = installed.get(device.getLauncherPkg());
        String requiredLauncher = device.getLauncherVersion();
        boolean mismatch = !device.isSkipLauncherVersionCheck() && launcher != null && launcher.getVersion() != null && !launcher.getVersion().isBlank()
                && requiredLauncher != null && !requiredLauncher.isBlank() && !"0".equals(requiredLauncher)
                && compareVersions(launcher.getVersion(), requiredLauncher) < 0;
        for (Application app : required) {
            if ((app.getUrl() == null && app.getUrlArm64() == null && app.getUrlArmeabi() == null)
                    || app.getType() != ApplicationType.app) continue;
            Application actual = installed.get(app.getPkg());
            if (actual == null) {
                if (app.getAction() == 1) return DeviceApplicationsStatus.FAILURE;
            } else if (app.getAction() == 2) {
                mismatch |= app.getVersion() != null && app.getVersion().equals(actual.getVersion());
            } else if (!"0".equals(app.getVersion()) && !app.isSkipVersion()) {
                mismatch |= actual.getVersion() == null || app.getVersion() == null
                        || compareVersions(actual.getVersion(), app.getVersion()) < 0;
            }
        }
        return mismatch ? DeviceApplicationsStatus.VERSION_MISMATCH : DeviceApplicationsStatus.SUCCESS;
    }

    public static DeviceConfigFilesStatus evaluateDeviceConfigurationFilesStatus(List<ConfigurationFile> required, DeviceInfo info) {
        Map<String, DeviceConfigurationFile> installed = new HashMap<>();
        if (info.getFiles() != null) {
            for (DeviceConfigurationFile file : info.getFiles()) {
                if (file != null && file.getPath() != null) installed.putIfAbsent(file.getPath(), file);
            }
        }
        boolean current = true;
        for (ConfigurationFile file : required) {
            DeviceConfigurationFile actual = installed.get(file.getDevicePath());
            if (actual == null) {
                if (!file.isRemove()) return DeviceConfigFilesStatus.MISSING;
                current = false;
            } else if (file.getLastUpdate() != null && actual.getLastUpdate() != null
                    && Math.abs(file.getLastUpdate() - actual.getLastUpdate()) > 3_600_000L) {
                current = false;
            }
        }
        return current ? DeviceConfigFilesStatus.UP_TO_DATE : DeviceConfigFilesStatus.OTHER;
    }

    // Returns -1 if v1 < v2, 0 if v1 == v2 and 1 if v1 > v2
    public static int compareVersions(String v1, String v2) {
        // Versions are numbers separated by a dot
        String v1d = v1.replaceAll("[^\\d.]", "");
        String v2d = v2.replaceAll("[^\\d.]", "");

        String[] v1n = v1d.split("\\.");
        String[] v2n = v2d.split("\\.");

        // One version could contain more digits than another
        int count = v1n.length < v2n.length ? v1n.length : v2n.length;

        for (int n = 0; n < count; n++) {
            try {
                int n1 = Integer.parseInt(v1n[n]);
                int n2 = Integer.parseInt(v2n[n]);
                if (n1 < n2) {
                    return -1;
                } else if (n1 > n2) {
                    return 1;
                }
                // If major version numbers are equals, continue to compare minor version numbers
            } catch (Exception e) {
                return 0;
            }
        }

        // Here we are if common parts are equal
        // Now we decide that if a version has more parts, it is considered as greater
        if (v1n.length < v2n.length) {
            return -1;
        } else if (v1n.length > v2n.length) {
            return 1;
        }
        return 0;
    }

}
