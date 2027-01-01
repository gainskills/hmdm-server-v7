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

package com.hmdm.persistence.mapper;

import java.util.List;
import org.apache.ibatis.cursor.Cursor;

import com.hmdm.persistence.domain.*;
import com.hmdm.service.DeviceApplicationsStatus;
import com.hmdm.service.DeviceConfigFilesStatus;
import org.apache.ibatis.annotations.*;
import com.hmdm.rest.json.DeviceLookupItem;

public interface DeviceMapper {

    int insertDevice(Device device);

    void insertDeviceGroups(@Param("id") Integer deviceId,
                            @Param("groups") List<Integer> groups);

    @Delete("""
            DELETE FROM deviceGroups WHERE deviceId = #{deviceId}
              AND groupId = ANY(#{ids,typeHandler=org.apache.ibatis.type.ArrayTypeHandler})
            """)
    void removeSelectedGroups(@Param("deviceId") int deviceId, @Param("ids") Integer[] ids);

    @Delete({"DELETE FROM deviceGroups " +
            "WHERE deviceId=#{deviceId} " +
            "  AND groupId IN ( " +
            "      SELECT groups.id " +
            "      FROM groups " +
            "      INNER JOIN users ON users.id = #{userId} " +
            "      WHERE groups.customerId = #{customerId} " +
            "      AND (users.allDevicesAvailable AND users.customerId = #{customerId} " +
            "           OR " +
            "           EXISTS (SELECT 1 FROM userDeviceGroupsAccess access WHERE groups.id = access.groupId AND access.userId = users.id)" +
            "      )" +
            "  )"})
    void removeDeviceGroupsByDeviceId(
            @Param("userId") int userId,
            @Param("customerId") int customerId,
            @Param("deviceId") Integer deviceId);

    void updateDevice(Device device);

    // Same rule as in device list queries: the device is in one of the groups available to the user
    @Select({"SELECT EXISTS (SELECT 1 FROM deviceGroups " +
            "INNER JOIN devices d ON d.id = deviceGroups.deviceId " +
            "INNER JOIN groups g ON g.id = deviceGroups.groupId AND g.customerId = d.customerId " +
            "INNER JOIN userDeviceGroupsAccess access ON access.groupId = g.id AND access.userId = #{userId} " +
            "WHERE deviceGroups.deviceId = #{deviceId})"})
    boolean isDeviceInUserGroups(@Param("userId") int userId, @Param("deviceId") int deviceId);

    Device getDeviceByNumber(@Param("number") String number);

    Device getDeviceByOldNumber(@Param("number") String number);

    // Numbers of all customers' devices: a device number is unique within the server.
    // Old numbers are in use until the device gets the new one
    @Select({"SELECT number FROM devices WHERE LEFT(number, LENGTH(#{prefix})) = #{prefix} " +
            "UNION " +
            "SELECT oldNumber FROM devices WHERE LEFT(oldNumber, LENGTH(#{prefix})) = #{prefix}"})
    List<String> getDeviceNumbersByPrefix(@Param("prefix") String prefix);

    Device getDeviceByNumberIgnoreCase(@Param("number") String number);

    Device getDeviceByImeiOrSerial(@Param("number") String number);

    @Select("SELECT id FROM devices WHERE id = #{id} AND customerId = #{customerId} FOR NO KEY UPDATE")
    @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
    Integer lockDeviceForGroupChange(@Param("id") int id, @Param("customerId") int customerId);

    Device getDeviceById(@Param("id") Integer id);

    // A status scan needs the configured launcher, but not device group rows.
    @Select("""
            SELECT d.id, d.configurationId, d.info, a.pkg AS launcherPkg, v.version AS launcherVersion
            FROM devices d
            JOIN configurations c ON c.id = d.configurationId AND c.customerId = d.customerId
            LEFT JOIN applicationVersions v ON v.id = c.mainAppId
            LEFT JOIN applications a ON a.id = v.applicationId
                AND (a.customerId = d.customerId OR EXISTS (
                    SELECT 1 FROM customers owner WHERE owner.id = a.customerId AND owner.master))
                AND NOT EXISTS (
                    SELECT 1 FROM configurationApplicationParameters p
                    WHERE p.configurationId = c.id AND p.applicationId = a.id AND p.skipVersionCheck)
            WHERE d.id = #{id}
            """)
    Device getDeviceForStatus(@Param("id") int id);

    @Select({"SELECT * FROM devices " +
            "WHERE configurationId = #{configurationId} AND customerId = #{customerId}"})
    List<Device> getAllConfigurationDevices(@Param("configurationId") int configurationId,
                                            @Param("customerId") int customerId);

    @Select({"SELECT * FROM devices " +
            "LEFT JOIN deviceGroups ON deviceGroups.deviceId = devices.id " +
            "WHERE deviceGroups.groupId = #{groupId} AND devices.customerId = #{customerId}"})
    List<Device> getAllGroupDevices(@Param("groupId") int groupId, @Param("customerId") int customerId);

    @Select({"SELECT * FROM devices " +
            "WHERE customerId = #{customerId}"})
    List<Device> getAllCustomerDevices(@Param("customerId") int customerId);

    default List<Device> getPushTargets(int customerId, Integer userId, Integer groupId,
                                        Integer configurationId, int afterId, int limit) {
        return getPushTargetsForGroups(customerId, userId, groupId == null ? null : new Integer[]{groupId},
                configurationId, afterId, limit);
    }

    default List<Device> getPushTargetsForGroups(int customerId, Integer userId, Integer[] groupIds,
                                                 Integer configurationId, int afterId, int limit) {
        return getPushTargetsForScopes(customerId, userId, groupIds,
                configurationId == null ? null : new Integer[]{configurationId}, afterId, limit);
    }

    List<Device> getPushTargetsForScopes(@Param("customerId") int customerId, @Param("userId") Integer userId,
                                         @Param("groupIds") Integer[] groupIds, @Param("configurationIds") Integer[] configurationIds,
                                         @Param("afterId") int afterId, @Param("limit") int limit);

    List<Device> getAllDevices(DeviceSearchRequest deviceSearchRequest);

    Cursor<Device> exportDevices(DeviceSearchRequest request);

    @Select({"SELECT COUNT(*) " +
            "FROM devices " +
            "WHERE customerId = #{customerId}"})
    Long countAllDevicesForCustomer(@Param("customerId") Integer customerId);

    @Select({"SELECT COUNT(*) " +
            "FROM devices"})
    Long countTotalDevices();

    Long countOnlineDevices();

    record DashboardCounts(String name, int online, int idle, int offline, int success, int mismatch,
                           int failure, long total, long enrolled, long recent) {}

    DashboardCounts dashboardCounts(@Param("userId") int userId, @Param("customerId") int customerId);

    List<DashboardCounts> dashboardByConfig(@Param("userId") int userId, @Param("customerId") int customerId);

    List<Integer> monthlyEnrollments(@Param("userId") int userId, @Param("customerId") int customerId,
                                     @Param("months") Long[] months);

    Long countAllDevices(DeviceSearchRequest filter);

    Long countAllDevicesForSummary(DeviceSummaryRequest filter);

    List<SummaryConfigItem> countDevicesByConfig(DeviceSummaryRequest filter);

    @Update({"UPDATE devices SET " +
            "  info = #{info}, " +
            "  infojson = #{info}::json, " +
            "  lastUpdate = CAST(EXTRACT(EPOCH FROM NOW()) * 1000 AS BIGINT), " +
            "  enrollTime = COALESCE(enrollTime, CAST(EXTRACT(EPOCH FROM NOW()) * 1000 AS BIGINT)), " +
            "  imeiUpdateTs = #{imeiUpdateTs}, " +
            "  publicIp = #{publicIp} " +
            "WHERE id = #{deviceId}"})
    void updateDeviceInfo(@Param("deviceId") Integer deviceId,
                          @Param("info") String info,
                          @Param("imeiUpdateTs") Long imeiUpdateTs,
                          @Param("publicIp") String publicIp);

    @Update({"UPDATE devices SET " +
            "  custom1 = #{custom1}, " +
            "  custom2 = #{custom2}, " +
            "  custom3 = #{custom3} " +
            "WHERE id = #{deviceId}"})
    void updateDeviceCustomProperties(@Param("deviceId") Integer deviceId,
                                      @Param("custom1") String custom1,
                                      @Param("custom2") String custom2,
                                      @Param("custom3") String custom3);

    @Update({"UPDATE devices SET oldNumber = null " +
            "WHERE id = #{deviceId}"})
    void clearOldNumber(@Param("deviceId") Integer deviceId);

    List<DeviceLookupItem> lookupDevices(@Param("userId") int userId,
                                         @Param("customerId") int customerId,
                                         @Param("filter") String filter,
                                         @Param("limit") int limit);

    @Delete({"DELETE FROM devices WHERE id = #{id}"})
    void removeDevice(@Param("id") Integer id);

    @Update({"UPDATE devices SET configurationId = #{configurationId} WHERE id = #{deviceId}"})
    void updateDeviceConfiguration(@Param("deviceId") Integer deviceId,
                                   @Param("configurationId") Integer configurationId);

    @Select(value = """
            UPDATE devices d SET configurationId = #{configurationId}
            WHERE d.id = #{deviceId} AND d.customerId = #{customerId}
              AND (NOT #{onlyUnreported} OR COALESCE(d.lastUpdate, 0) = 0)
              AND (#{userId,jdbcType=INTEGER} IS NULL OR EXISTS (
                  SELECT 1 FROM deviceGroups dg
                  JOIN groups g ON g.id = dg.groupId AND g.customerId = d.customerId
                  JOIN userDeviceGroupsAccess a ON a.groupId = g.id AND a.userId = #{userId}
                  WHERE dg.deviceId = d.id))
            RETURNING d.id, d.number, d.oldNumber
            """, affectData = true)
    @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
    Device assignConfiguration(@Param("deviceId") Integer deviceId, @Param("configurationId") Integer configurationId,
                               @Param("customerId") int customerId, @Param("userId") Integer restrictedUserId,
                               @Param("onlyUnreported") boolean onlyUnreported);

    @Update({"UPDATE devices SET description = #{description} WHERE id = #{deviceId}"})
    void updateDeviceDescription(@Param("deviceId") Integer deviceId,
                                 @Param("description") String newDeviceDesc);

    @Update({"UPDATE devices SET fastSearch = RIGHT(number, #{fastSearchChars}) WHERE fastSearch IS NULL " +
            " OR LENGTH(fastSearch) != #{fastSearchChars}"})
    void updateFastSearch(@Param("fastSearchChars") Integer fastSearchChars);

    record GroupAccess(int id, boolean allowed) {}

    @Select("""
            SELECT g.id, (#{userId,jdbcType=INTEGER} IS NULL OR EXISTS (
                SELECT 1 FROM userDeviceGroupsAccess a
                WHERE a.groupId = g.id AND a.userId = #{userId}
            )) AS allowed
            FROM groups g
            WHERE g.customerId = #{customerId}
              AND g.id = ANY(#{ids,typeHandler=org.apache.ibatis.type.ArrayTypeHandler})
            """)
    List<GroupAccess> groupAccess(@Param("customerId") int customerId,
                                  @Param("userId") Integer restrictedUserId,
                                  @Param("ids") Integer[] ids);

    @Select("""
            SELECT COUNT(*)
            FROM applications a
            INNER JOIN customers c ON c.id = a.customerId
            WHERE (a.customerId = #{customerId} OR c.master = TRUE)
              AND a.id = ANY(#{ids,typeHandler=org.apache.ibatis.type.ArrayTypeHandler})
            """)
    int countAccessibleApplications(@Param("customerId") int customerId,
                                    @Param("ids") Integer[] ids);

    List<Group> getAllGroups(@Param("customerId") int customerId,
                             @Param("userId") Integer userId);

    List<Group> getAllGroupsByValue(@Param("customerId") int customerId,
                                    @Param("value") String value,
                                    @Param("userId") Integer userId);

    @Select({"SELECT * FROM groups WHERE customerId=#{customerId} AND name = #{name}"})
    Group getGroupByName(@Param("customerId") int customerId, @Param("name") String name);

    @Insert({"INSERT INTO groups (name, customerId) VALUES (#{name}, #{customerId})"})
    @Options(useGeneratedKeys = true, keyProperty = "id")
    void insertGroup(Group group);

    @Update({"UPDATE groups SET name = #{name} WHERE id = #{id}"})
    void updateGroup(Group group);

    @Select({"SELECT COUNT(*) " +
            "FROM deviceGroups " +
            "WHERE groupId = #{groupId}"})
    Long countDevicesByGroupId(@Param("groupId") Integer groupId);

    @Delete({"DELETE FROM groups WHERE id = #{id}"})
    void removeGroupById(@Param("id") Integer id);

    @Select({"SELECT * FROM groups WHERE id = #{id}"})
    Group getGroupById(@Param("id") Integer id);

    @Select("SELECT devices.id FROM devices WHERE customerId = #{customerId} AND configurationId = #{configurationId}")
    List<Device> getDeviceIdsByConfigurationId(@Param("customerId") Integer customerId,
                                               @Param("configurationId") int configurationId);

    @Select("SELECT devices.id FROM devices WHERE configurationId = #{configurationId}")
    List<Device> getDeviceIdsBySoleConfigurationId(@Param("configurationId") int configurationId);

    void insertDeviceApplicationSettings(@Param("id") Integer deviceId,
                                         @Param("appSettings") List<ApplicationSetting> applicationSettings);

    @Delete("DELETE FROM deviceApplicationSettings WHERE extRefId = #{id}")
    void deleteDeviceApplicationSettings(@Param("id") Integer deviceId);

    @Select("SELECT " +
            "    deviceApps.app ->> 'pkg' AS pkg, " +
            "    deviceApps.app ->> 'version' AS version, " +
            "    deviceApps.app ->> 'name' AS name " +
            "FROM (" +
            "    SELECT jsonb_array_elements(infojson -> 'applications') AS app " +
            "    FROM devices " +
            "    WHERE id = #{deviceId}" +
            ") deviceApps")
    List<DeviceApplication> getDeviceInstalledApplications(@Param("deviceId") int deviceId);

    @Update("INSERT INTO deviceStatuses (deviceId, configFilesStatus, applicationsStatus) " +
            "VALUES (#{deviceId}, #{filesStatus}, #{appsStatus})" +
            "ON CONFLICT ON CONSTRAINT deviceStatuses_pr_key DO " +
            "UPDATE SET configFilesStatus = EXCLUDED.configFilesStatus, applicationsStatus = EXCLUDED.applicationsStatus " +
            "WHERE deviceStatuses.configFilesStatus IS DISTINCT FROM EXCLUDED.configFilesStatus " +
            "OR deviceStatuses.applicationsStatus IS DISTINCT FROM EXCLUDED.applicationsStatus")
    int updateDeviceStatuses(@Param("deviceId") Integer deviceId,
                             @Param("filesStatus") DeviceConfigFilesStatus deviceConfigFilesStatus,
                             @Param("appsStatus") DeviceApplicationsStatus deviceApplicatiosStatus);

    @Select("""
            SELECT EXISTS (
                SELECT 1 FROM devices d JOIN users u ON u.id = #{userId}
                WHERE d.customerId = #{customerId}
                  AND (d.configurationId = ANY(#{configs,typeHandler=org.apache.ibatis.type.ArrayTypeHandler})
                       OR d.id = ANY(#{devices,typeHandler=org.apache.ibatis.type.ArrayTypeHandler}))
                  AND (u.allDevicesAvailable OR EXISTS (
                      SELECT 1 FROM deviceGroups dg JOIN userDeviceGroupsAccess a ON a.groupId = dg.groupId
                      JOIN groups g ON g.id = dg.groupId AND g.customerId = d.customerId
                      WHERE dg.deviceId = d.id AND a.userId = u.id)))
            """)
    boolean hasVisiblePendingDevices(@Param("userId") int userId, @Param("customerId") int customerId,
                                     @Param("configs") Integer[] configs, @Param("devices") Integer[] devices);

    @Select("SELECT id FROM devices")
    List<Integer> getAllDeviceIds();

    @Select("SELECT id FROM devices WHERE configurationId = #{configurationId} AND id > #{after} ORDER BY id LIMIT 250")
    List<Integer> getConfigurationDeviceIdsAfter(@Param("configurationId") int configurationId, @Param("after") int after);

    @Select("SELECT id FROM devices WHERE id > #{after} ORDER BY id LIMIT 250")
    List<Integer> getDeviceIdsAfter(@Param("after") int after);
}
