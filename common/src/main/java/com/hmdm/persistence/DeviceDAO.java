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

import java.io.IOException;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import com.google.inject.Injector;
import com.google.inject.Key;
import com.google.inject.Singleton;
import com.google.inject.name.Named;
import com.hmdm.event.ConfigurationUpdatedEvent;
import com.hmdm.event.DeviceInfoUpdatedEvent;
import com.hmdm.event.EventService;
import com.hmdm.persistence.domain.*;
import com.hmdm.rest.json.*;
import com.hmdm.service.DeviceApplicationsStatus;
import com.hmdm.service.DeviceConfigFilesStatus;
import org.mybatis.guice.transactional.Transactional;
import com.hmdm.persistence.mapper.ConfigurationMapper;
import com.hmdm.persistence.mapper.DeviceMapper;
import com.hmdm.persistence.mapper.DeviceMapper.DashboardCounts;
import com.hmdm.security.SecurityContext;
import com.hmdm.security.SecurityException;

@Singleton
public class DeviceDAO extends AbstractDAO<Device> {
    private final DeviceMapper mapper;
    private final ConfigurationMapper configurationMapper;
    private final ApplicationSettingDAO applicationSettingDAO;

    private final Set<DeviceListHook> deviceListHooks;
    private final EventService eventService;
    private final int fastSearchChars;

    @Inject
    public DeviceDAO(DeviceMapper mapper, ConfigurationMapper configurationMapper,
                     ApplicationSettingDAO applicationSettingDAO, Injector injector,
                     EventService eventService, @Named("device.fast.search.chars") int fastSearchChars) {
        this.mapper = mapper;
        this.configurationMapper = configurationMapper;
        this.applicationSettingDAO = applicationSettingDAO;
        this.eventService = eventService;
        this.fastSearchChars = fastSearchChars;

        // TODO : Such a logic needs to be extracted into some utility service
        Set<DeviceListHook> hooks = new HashSet<>();
        for (Key<?> key : injector.getAllBindings().keySet()) {
            if (DeviceListHook.class.isAssignableFrom(key.getTypeLiteral().getRawType())) {
                DeviceListHook hook = (DeviceListHook) injector.getInstance(key);
                hooks.add(hook);
            }
        }

        this.deviceListHooks = hooks;
    }

    // UNSECURE, for sending stats (by superadmin in multi-tenant setup) only
    public long getTotalDevicesCount() {
        return this.mapper.countTotalDevices();
    }

    // UNSECURE, for sending stats (by superadmin in multi-tenant setup) only
    public long getOnlineDevicesCount() {
        return this.mapper.countOnlineDevices();
    }

    public long getTotalDevicesCount(User user,
                                     DeviceConfigFilesStatus fileStatus,
                                     DeviceApplicationsStatus appStatus,
                                     Long minEnrollTime,
                                     Long maxEnrollTime,
                                     Long minOnlineTime,
                                     Long maxOnlineTime) {
        if (user == null) {
            return 0;
        }
        DeviceSummaryRequest filter = new DeviceSummaryRequest(
                user.getId(),
                user.getCustomerId(),
                fileStatus,
                appStatus,
                minEnrollTime,
                maxEnrollTime,
                minOnlineTime,
                maxOnlineTime,
                null
        );
        Long count = this.mapper.countAllDevicesForSummary(filter);
        if (count == null) {
            return 0;
        }
        return count.intValue();
    }

    private static User requireUser() {
        return Optional.ofNullable(SecurityContext.get())
                .flatMap(SecurityContext::getCurrentUser)
                .orElseThrow(SecurityException::onAnonymousAccess);
    }

    public void forEachPushTarget(Integer groupId, Integer configurationId, Consumer<Device> send) {
        var user = requireUser();
        forEachPushTarget(mapper, user.getCustomerId(), Objects.requireNonNull(user.getId()),
                groupId, configurationId, send);
    }

    // A configuration change affects every device using it, including devices outside the editor's groups.
    public void forEachConfigurationPushTarget(int configurationId, Consumer<Device> send) {
        var user = requireUser();
        forEachPushTarget(mapper, user.getCustomerId(), null, null, configurationId, send);
    }

    public void forEachGroupPushTarget(Set<Integer> groupIds, Consumer<Device> send) {
        forEachScopedPushTarget(groupIds, Set.of(), send);
    }

    public void forEachScopedPushTarget(Set<Integer> groupIds, Set<Integer> configurationIds, Consumer<Device> send) {
        if (groupIds.isEmpty() && configurationIds.isEmpty()) return;
        var user = requireUser();
        int userId = Objects.requireNonNull(user.getId());
        Integer[] groups = groupIds.isEmpty() ? null : groupIds.toArray(Integer[]::new);
        Integer[] configs = configurationIds.isEmpty() ? null : configurationIds.toArray(Integer[]::new);
        sendPages((after, limit) -> mapper.getPushTargetsForScopes(user.getCustomerId(), userId, groups, configs, after, limit), send);
    }

    // Release each page's database session before sending.
    static void forEachPushTarget(DeviceMapper mapper, int customerId, Integer userId,
                                  Integer groupId, Integer configurationId, Consumer<Device> send) {
        sendPages((after, limit) -> mapper.getPushTargets(customerId, userId, groupId, configurationId, after, limit), send);
    }

    private static void sendPages(java.util.function.BiFunction<Integer, Integer, List<Device>> fetch, Consumer<Device> send) {
        int afterId = 0;
        int batchSize = 500;
        while (true) {
            List<Device> targets = fetch.apply(afterId, batchSize);
            targets.forEach(send);
            if (targets.size() < batchSize) {
                return;
            }
            afterId = targets.getLast().getId();
        }
    }

    public List<Device> getAllDevices() {
        DeviceSearchRequest request = new DeviceSearchRequest();
        List<Device> devices = getListWithCurrentUser(currentUser -> {
            request.setCustomerId(currentUser.getCustomerId());
            request.setUserId(currentUser.getId());
            request.setPageSize(1000000);
            return this.mapper.getAllDevices(request);
        });
        return devices;
    }

    public PaginatedData<Device> getAllDevices(DeviceSearchRequest request) {
        List<Device> devices = getListWithCurrentUser(currentUser -> {
            request.setCustomerId(currentUser.getCustomerId());
            request.setUserId(currentUser.getId());
            return this.mapper.getAllDevices(request);
        });

        return new PaginatedData<>(applyListHooks(devices), this.mapper.countAllDevices(request));
    }

    private List<Device> applyListHooks(List<Device> devices) {
        for (DeviceListHook hook : deviceListHooks) {
            devices = hook.handle(devices);
        }
        return devices;
    }

    @FunctionalInterface
    public interface ExportWriter {
        void write(List<Device> devices) throws IOException;
    }

    @Transactional
    public void exportDevices(DeviceSearchRequest request, ExportWriter writer) throws IOException {
        var user = requireUser();
        request.setCustomerId(user.getCustomerId());
        request.setUserId(user.getId());
        try (var cursor = mapper.exportDevices(request)) {
            var batch = new ArrayList<Device>(500);
            for (var device : cursor) {
                batch.add(device);
                if (batch.size() == 500) {
                    writer.write(applyListHooks(batch));
                    batch = new ArrayList<>(500);
                }
            }
            if (!batch.isEmpty()) writer.write(applyListHooks(batch));
        }
    }

    public List<Device> getDeviceIdsByConfigurationId(int configurationId) {
        return getList(customerId -> this.mapper.getDeviceIdsByConfigurationId(customerId, configurationId));
    }

    public List<ApplicationSetting> getDeviceApplicationSettings(int deviceId) {
        final Device dbDevice = getDeviceById(deviceId);
        if (dbDevice != null) {
            final List<ApplicationSetting> deviceAppSettings
                    = this.applicationSettingDAO.getApplicationSettingsByDeviceId(dbDevice.getId());
            return deviceAppSettings;
        } else {
            return new ArrayList<>();
        }
    }

    public void removeDeviceById(Integer id) {
        updateById(
                id,
                this::getDeviceByIdWithGroupCheck,
                device -> this.mapper.removeDevice(device.getId()),
                SecurityException::onDeviceAccessViolation
        );
    }

    public void updateDeviceConfiguration(Integer deviceId, Integer configurationId) {
        boolean[] updated = {false};
        updateById(
                deviceId,
                this::getDeviceByIdWithGroupCheck,
                device -> {
                    // The configuration comes from the client and must belong to the device's customer
                    checkConfigurationOwner(configurationId, device.getCustomerId());
                    this.mapper.updateDeviceConfiguration(device.getId(), configurationId);
                    updated[0] = true;
                },
                SecurityException::onDeviceAccessViolation
        );
        if (updated[0]) {
            eventService.fireEvent(new DeviceInfoUpdatedEvent(deviceId));
        }
    }

    // Commit each assignment before sending, preserving partial completion in request order.
    public Integer updateDeviceConfigurations(List<Integer> ids, Integer configurationId, boolean onlyUnreported,
                                              Consumer<Device> notify) {
        if (ids.isEmpty()) return null;
        var user = requireUser();
        checkConfigurationOwner(configurationId, user.getCustomerId());
        Integer restricted = user.isSuperAdmin() || user.isAllDevicesAvailable() ? null : Objects.requireNonNull(user.getId());
        Integer firstAssigned = null;
        for (Integer id : ids) {
            Device target = mapper.assignConfiguration(id, configurationId, user.getCustomerId(), restricted, onlyUnreported);
            if (target == null) {
                // Preserve the distinction between a missing device and an access violation.
                getDeviceById(id);
                continue;
            }
            if (firstAssigned == null) firstAssigned = id;
            eventService.fireEvent(new DeviceInfoUpdatedEvent(id));
            notify.accept(target);
        }
        return firstAssigned;
    }

    public Device changeDeviceGroups(int id, List<LookupItem> groups, boolean add) {
        Device changed = applyGroupChanges(id, groups, add);
        if (changed != null) eventService.fireEvent(new DeviceInfoUpdatedEvent(id));
        return changed;
    }

    @Transactional
    protected Device applyGroupChanges(int id, List<LookupItem> groups, boolean add) {
        // Read memberships in a fresh statement after a competing edit commits.
        mapper.lockDeviceForGroupChange(id, requireUser().getCustomerId());
        Device stored = getDeviceById(id);
        if (stored == null) return null;
        var allowed = validateAndFilterDeviceGroups(groups, stored.getCustomerId(), null);
        var existing = stored.getGroups().stream().map(LookupItem::getId).collect(Collectors.toSet());
        var changed = allowed.stream().filter(group -> existing.contains(group) != add).toList();
        if (changed.isEmpty()) return null;
        if (add) mapper.insertDeviceGroups(id, changed);
        else mapper.removeSelectedGroups(id, changed.toArray(Integer[]::new));
        return stored;
    }

    public Device getDeviceByNumber(String number) {
        return checkDeviceGroupAccess(getSingleRecord(() -> this.mapper.getDeviceByNumber(number), SecurityException::onDeviceAccessViolation));
    }

    /**
     * <p>Generates a number not used by any device: the prefix and the first free sequence number.</p>
     *
     * @param prefix a prefix of the device number.
     * @param digits a minimum length of the sequence number, padded with zeros.
     * @return a free device number.
     */
    public String generateDeviceNumber(String prefix, int digits) {
        Set<String> usedNumbers = new HashSet<>(this.mapper.getDeviceNumbersByPrefix(prefix));
        int i = 1;
        String number;
        do {
            number = prefix + String.format("%0" + digits + "d", i++);
        } while (usedNumbers.contains(number));
        return number;
    }

    public Device getDeviceByNumberIgnoreCase(String number) {
        return checkDeviceGroupAccess(getSingleRecord(() -> this.mapper.getDeviceByNumberIgnoreCase(number), SecurityException::onDeviceAccessViolation));
    }

    public void insertDevice(Device device) {
        if (SecurityContext.get().getCurrentUser().isEmpty()) return;
        insertDeviceWithGroups(device);
        eventService.fireEvent(new DeviceInfoUpdatedEvent(device.getId()));
    }

    // Guice commits the intercepted write before returning to the event publisher.
    @Transactional
    protected void insertDeviceWithGroups(Device device) {
        insertRecord(device, d -> {
            // The configuration and groups come from the client and must belong to the current customer/user
            checkConfigurationOwner(d.getConfigurationId(), d.getCustomerId());
            List<Integer> groupIds = validateAndFilterDeviceGroups(d.getGroups(), d.getCustomerId(), null);
            d.updateFastSearch(fastSearchChars);
            this.mapper.insertDevice(d);
            if (!groupIds.isEmpty()) {
                this.mapper.insertDeviceGroups(d.getId(), groupIds);
            }
        });
    }

    /**
     * <p>Updates the device data in persistent data store. The reference to related customer account and last update
     * time of the device are not affected by this method.</p>
     *
     * @param device a device to be updated.
     * @throws SecurityException if current user is not authorized to update this device.
     */
    public void updateDevice(Device device) {
        if (updateDeviceWithGroups(device)) {
            eventService.fireEvent(new DeviceInfoUpdatedEvent(device.getId()));
        }
    }

    @Transactional
    protected boolean updateDeviceWithGroups(Device device) {
        Device stored = getDeviceByIdWithGroupCheck(device.getId());
        if (stored == null) return false;
        updateRecord(stored, id -> stored, dbDevice -> {
            device.setCustomerId(dbDevice.getCustomerId());
            // The configuration and groups come from the client and must belong to the device's customer/user;
            // otherwise the device would sync the configuration or attach to groups of another customer
            checkConfigurationOwner(device.getConfigurationId(), device.getCustomerId());
            List<Integer> groupIdsToInsert = validateAndFilterDeviceGroups(
                    device.getGroups(), device.getCustomerId(), dbDevice.getGroups());
            device.updateFastSearch(fastSearchChars);

            final Integer currentUserId = SecurityContext.get().getCurrentUser().get().getId();
            this.mapper.updateDevice(device);
            this.mapper.removeDeviceGroupsByDeviceId(currentUserId, device.getCustomerId(), device.getId());
            if (!groupIdsToInsert.isEmpty()) {
                this.mapper.insertDeviceGroups(device.getId(), groupIdsToInsert);
            }
        }, SecurityException::onDeviceAccessViolation);
        return true;
    }

    /**
     * Validates that every submitted group belongs to {@code customerId} and (for restricted users) is either
     * accessible to the current user or already preserved on {@code existingGroups}. Returns the group IDs
     * that should be inserted after {@code removeDeviceGroupsByDeviceId} (excluding already-preserved groups
     * outside the restricted user's scope so no duplicates are inserted).
     */
    private List<Integer> validateAndFilterDeviceGroups(List<LookupItem> groups,
                                                        int customerId,
                                                        List<LookupItem> existingGroups) {
        if (groups == null || groups.isEmpty()) {
            return Collections.emptyList();
        }
        User currentUser = SecurityContext.get().getCurrentUser().orElse(null);
        boolean restrictedUser = currentUser != null
                && !currentUser.isSuperAdmin()
                && !currentUser.isAllDevicesAvailable();

        Set<Integer> submitted = new LinkedHashSet<>();
        for (LookupItem item : groups) {
            if (item == null || item.getId() <= 0) throw SecurityException.onCustomerDataAccessViolation(0, "group");
            submitted.add(item.getId());
        }
        Map<Integer, Boolean> access = mapper.groupAccess(customerId,
                        restrictedUser ? currentUser.getId() : null, submitted.toArray(Integer[]::new))
                .stream().collect(Collectors.toMap(DeviceMapper.GroupAccess::id, DeviceMapper.GroupAccess::allowed));
        Set<Integer> existingGroupIds = existingGroups == null
                ? Collections.emptySet()
                : existingGroups.stream()
                        .filter(Objects::nonNull)
                        .map(LookupItem::getId)
                        .collect(Collectors.toSet());

        List<Integer> toInsert = new ArrayList<>();
        for (int groupId : submitted) {
            Boolean allowed = access.get(groupId);
            if (allowed == null || (!allowed && !existingGroupIds.contains(groupId))) {
                throw SecurityException.onCustomerDataAccessViolation(groupId, "group");
            }
            // Restricted users leave existing out-of-scope memberships untouched.
            if (allowed) toInsert.add(groupId);
        }
        return toInsert;
    }

    public Device getDeviceById(Integer deviceId) {
        return checkDeviceGroupAccess(getSingleRecord(() -> this.mapper.getDeviceById(deviceId), SecurityException::onDeviceAccessViolation));
    }

    /**
     * <p>Checks that a configuration assigned to a device belongs to the device's customer.</p>
     *
     * @param configurationId an ID of the configuration (<code>null</code> is not checked).
     * @param customerId an ID of the device's customer.
     * @throws SecurityException if the configuration doesn't exist or belongs to another customer.
     */
    void checkConfigurationOwner(Integer configurationId, int customerId) {
        if (configurationId == null) {
            return;
        }
        Configuration configuration = this.configurationMapper.getConfigurationById(configurationId);
        if (configuration == null || configuration.getCustomerId() != customerId) {
            throw SecurityException.onConfigurationAccessViolation(configurationId);
        }
    }

    /**
     * <p>Loads the device by ID for update or deletion, checking the device group restrictions of the current user.
     * The customer is checked by <code>updateById</code>.</p>
     */
    private Device getDeviceByIdWithGroupCheck(Integer deviceId) {
        return checkDeviceGroupAccess(this.mapper.getDeviceById(deviceId));
    }

    /**
     * <p>Checks that the current user may access the device with respect to device group restrictions: a user
     * restricted to some device groups may only access devices of those groups (list queries apply the same rule).</p>
     *
     * @param device a device to check (may be <code>null</code>).
     * @return the same device.
     * @throws SecurityException if the device is not in any of the groups available to the current user.
     */
    Device checkDeviceGroupAccess(Device device) {
        if (device == null) {
            return null;
        }
        boolean allowed = SecurityContext.get().getCurrentUser()
                .map(u -> u.isSuperAdmin() || u.isAllDevicesAvailable() ||
                        this.mapper.isDeviceInUserGroups(u.getId(), device.getId()))
                // No user in the context: the customer check is done by getSingleRecord / updateById
                .orElse(true);
        if (!allowed) {
            throw SecurityException.onDeviceAccessViolation(device);
        }
        return device;
    }

    /**
     * <p>Gets the applications installed on specified device.</p>
     *
     * @param deviceId an ID of a device.
     * @return a list of applications reported as installed on specified device.
     */
    @Transactional
    public List<DeviceApplication> getDeviceInstalledApplications(int deviceId) {
        final Device dbDevice = getDeviceById(deviceId);
        if (dbDevice != null) {
            return this.mapper.getDeviceInstalledApplications(dbDevice.getId());
        } else {
            return new ArrayList<>();
        }
    }

    /**
     * <p>Gets the lookup list of devices matching the specified filter.</p>
     *
     * @param filter a filter to be used for filtering the records.
     * @param resultsCount a maximum number of items to be included to list.
     * @return a response with list of devices matching the specified filter.
     */
    public List<DeviceLookupItem> findDevices(String filter, int resultsCount) {
        String searchFilter = filter != null ? '%' + filter.trim() + '%' : "%";
        return SecurityContext.get().getCurrentUser()
                .map(u -> this.mapper.lookupDevices(u.getId(), u.getCustomerId(), searchFilter, resultsCount))
                .orElse(new ArrayList<>());
    }

    @Transactional
    public void saveDeviceApplicationSettings(Integer deviceId, List<ApplicationSetting> applicationSettings) {
        final Device dbDevice = getDeviceById(deviceId);
        if (dbDevice != null) {
            if (applicationSettings != null && !applicationSettings.isEmpty()) {
                Set<Integer> appIds = new LinkedHashSet<>();
                for (ApplicationSetting setting : applicationSettings) {
                    if (setting == null || setting.getApplicationId() == null || setting.getApplicationId() <= 0) {
                        throw SecurityException.onApplicationAccessViolation(0);
                    }
                    appIds.add(setting.getApplicationId());
                }
                if (this.mapper.countAccessibleApplications(dbDevice.getCustomerId(), appIds.toArray(Integer[]::new)) != appIds.size()) {
                    throw SecurityException.onCustomerDataAccessViolation(dbDevice.getCustomerId(), 0, "application");
                }
            }
            this.mapper.deleteDeviceApplicationSettings(dbDevice.getId());
            // An empty list would produce "INSERT ... VALUES" with no rows
            if (applicationSettings != null && !applicationSettings.isEmpty()) {
                this.mapper.insertDeviceApplicationSettings(dbDevice.getId(), applicationSettings);
            }
        }
    }

    /**
     * <p>Updates the description for the specified device.</p>
     *
     * @param deviceId an ID of a device to update description for.
     * @param newDeviceDescription a new device description.
     * @throws SecurityException if current user is not authorized to update the specified device description.
     */
    @Transactional
    public void updateDeviceDescription(Integer deviceId, String newDeviceDescription) {
        updateById(
                deviceId,
                this::getDeviceByIdWithGroupCheck,
                device -> this.mapper.updateDeviceDescription(deviceId, newDeviceDescription),
                SecurityException::onDeviceAccessViolation
        );
    }

    public boolean isStatusRefreshPending() {
        var pending = eventService.pendingStatuses();
        if (eventService.isScanningStatuses()) return true;
        if (pending.isEmpty()) return false;
        var configurations = new ArrayList<Integer>();
        var devices = new ArrayList<Integer>();
        for (var event : pending) {
            if (event instanceof ConfigurationUpdatedEvent update) configurations.add(update.getConfigurationId());
            if (event instanceof DeviceInfoUpdatedEvent update) devices.add(update.getDeviceId());
        }
        return SecurityContext.get().getCurrentUser()
                .map(user -> mapper.hasVisiblePendingDevices(user.getId(), user.getCustomerId(),
                        configurations.toArray(Integer[]::new), devices.toArray(Integer[]::new)))
                .orElse(false);
    }

    private static ChartItem chartItem(String label, int count) {
        ChartItem item = new ChartItem();
        item.setStringAttr(label);
        item.setNumber(count);
        return item;
    }

    public record Dashboard(DashboardCounts counts, List<DashboardCounts> configurations, List<ChartItem> monthly) {
        public List<ChartItem> statusSummary() {
            return DeviceDAO.statusSummary(counts);
        }

        public List<ChartItem> installSummary() {
            return DeviceDAO.installSummary(counts);
        }
    }

    private static List<ChartItem> statusSummary(DashboardCounts counts) {
        return List.of(chartItem("green", counts.online()), chartItem("yellow", counts.idle()),
                chartItem("red", counts.offline()));
    }

    private static List<ChartItem> installSummary(DashboardCounts counts) {
        return List.of(chartItem("SUCCESS", counts.success()), chartItem("VERSION_MISMATCH", counts.mismatch()),
                chartItem("FAILURE", counts.failure()));
    }

    // PostgreSQL now() is stable throughout the transaction, including the per-configuration counts.
    @Transactional
    public Dashboard getDashboard() {
        return SecurityContext.get().getCurrentUser().map(u -> new Dashboard(
                mapper.dashboardCounts(u.getId(), u.getCustomerId()),
                mapper.dashboardByConfig(u.getId(), u.getCustomerId()), getDevicesEnrolledMonthly())).orElse(null);
    }

    public List<ChartItem> getStatusSummary() {
        return SecurityContext.get().getCurrentUser()
                .map(u -> statusSummary(mapper.dashboardCounts(u.getId(), u.getCustomerId()))).orElse(null);
    }

    public List<ChartItem> getInstallSummary() {
        return SecurityContext.get().getCurrentUser()
                .map(u -> installSummary(mapper.dashboardCounts(u.getId(), u.getCustomerId()))).orElse(null);
    }

    @Transactional
    public Long countEnrolled(long lastEnrollTime) {
        return SecurityContext.get().getCurrentUser()
                .map(u -> {
                    DeviceSummaryRequest filter = new DeviceSummaryRequest(
                            u.getId(), u.getCustomerId(),
                            null, null, lastEnrollTime, null, null, null, null
                    );
                    return this.mapper.countAllDevicesForSummary(filter);
                })
                .orElse(0l);
    }

    @Transactional
    public List<SummaryConfigItem> getSummaryByConfig(DeviceSummaryRequest condition,
                                                      List<SummaryConfigItem> topConfigs) {
        return SecurityContext.get().getCurrentUser()
                .map(u -> {
                    List<Integer> configIds = null;
                    if (topConfigs != null) {
                        configIds = new LinkedList<>();
                        for (SummaryConfigItem summaryConfigItem : topConfigs) {
                            configIds.add(summaryConfigItem.getId());
                        }
                        ;
                    }

                    DeviceSummaryRequest filter = new DeviceSummaryRequest(
                            u.getId(), u.getCustomerId(),
                            condition.getFileStatus(),
                            condition.getAppStatus(),
                            condition.getMinEnrollTime(),
                            condition.getMaxEnrollTime(),
                            condition.getMinOnlineTime(),
                            condition.getMaxOnlineTime(),
                            configIds != null ? configIds : condition.getConfigIds()
                    );
                    List<SummaryConfigItem> result = mapper.countDevicesByConfig(filter);
                    if (topConfigs != null) {
                        // Sort result to correspond configIds
                        List<SummaryConfigItem> result1 = new LinkedList<>();
                        for (SummaryConfigItem baseItem : topConfigs) {
                            boolean zero = true;
                            for (SummaryConfigItem c : result) {
                                if (c.getId() == baseItem.getId()) {
                                    result1.add(c);
                                    zero = false;
                                    break;
                                }
                            }
                            if (zero) {
                                // Result not present, which means zero value; copy to avoid mutating topConfigs
                                SummaryConfigItem zeroItem = new SummaryConfigItem();
                                zeroItem.setId(baseItem.getId());
                                zeroItem.setName(baseItem.getName());
                                zeroItem.setCounter(0);
                                result1.add(zeroItem);
                            }
                        }
                        return result1;
                    }
                    return result;
                })
                .orElse(null);
    }

    public List<ChartItem> getDevicesEnrolledMonthly() {
        return SecurityContext.get().getCurrentUser()
                .map(u -> {
                    ZoneId zone = ZoneId.systemDefault();
                    YearMonth first = YearMonth.now(zone).minusMonths(11);
                    Long[] months = new Long[13];
                    for (int i = 0; i < months.length; i++) {
                        months[i] = first.plusMonths(i).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli();
                    }
                    var counts = mapper.monthlyEnrollments(u.getId(), u.getCustomerId(), months);
                    var label = DateTimeFormatter.ofPattern("MM/yy");
                    List<ChartItem> result = new ArrayList<>(12);
                    for (int i = 0; i < 12; i++) {
                        result.add(chartItem(first.plusMonths(i).format(label), counts.get(i)));
                    }
                    return result;
                })
                .orElse(null);

    }

}
