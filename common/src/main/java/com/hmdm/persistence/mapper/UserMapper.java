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

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.SelectKey;
import org.apache.ibatis.annotations.Update;
import com.hmdm.persistence.domain.User;
import com.hmdm.persistence.domain.UserRole;

import com.hmdm.rest.json.LookupItem;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

public interface UserMapper {

    User findByLogin(@Param("login") String login);

    User findByEmail(@Param("email") String email);

    User findByPasswordResetToken(@Param("token") String token);

    // A new password recovery token sent by email, with the time of issue (recovery tokens expire)
    @Update({"UPDATE users SET passwordResetToken=#{token}, passwordResetTime=#{ts} WHERE id=#{id}"})
    void setPasswordRecoveryToken(@Param("id") int id, @Param("token") String token, @Param("ts") long ts);

    User findById(@Param("userId") Integer userId);

    User findFullById(@Param("userId") Integer userId);

    @Update("UPDATE users SET name = #{name}, email = #{email} WHERE id = #{id} AND customerId = #{customerId}")
    int updateContactDetails(User user);

    @Update("UPDATE users SET authToken=#{token} WHERE id=#{expected.id} AND customerId=#{expected.customerId} " +
            "AND (authToken IS NULL OR authToken = '') " +
            "AND password IS NOT DISTINCT FROM #{expected.password} " +
            "AND authData IS NOT DISTINCT FROM #{expected.authData} " +
            "AND passwordReset IS NOT DISTINCT FROM #{expected.passwordReset} " +
            "AND passwordResetToken IS NOT DISTINCT FROM #{expected.passwordResetToken} " +
            "AND passwordResetTime IS NOT DISTINCT FROM #{expected.passwordResetTime}")
    int initializeAuthToken(@Param("expected") User expected, @Param("token") String token);

    @Update("UPDATE users SET twoFactorSecret=#{secret} WHERE id=#{expected.id} AND customerId=#{expected.customerId} " +
            "AND authToken=#{expected.authToken} AND passwordReset=false AND twoFactorAccepted=false " +
            "AND passwordResetToken IS NOT DISTINCT FROM #{expected.passwordResetToken} " +
            "AND passwordResetTime IS NOT DISTINCT FROM #{expected.passwordResetTime} " +
            "AND (twoFactorSecret IS NULL OR btrim(twoFactorSecret)='')")
    int initializeTwoFactorSecret(@Param("expected") User expected, @Param("secret") String secret);

    @Update("UPDATE users SET twoFactorAccepted=true WHERE id=#{expected.id} AND customerId=#{expected.customerId} " +
            "AND authToken=#{expected.authToken} AND twoFactorSecret=#{expected.twoFactorSecret} AND passwordReset=false " +
            "AND passwordResetToken IS NOT DISTINCT FROM #{expected.passwordResetToken} " +
            "AND passwordResetTime IS NOT DISTINCT FROM #{expected.passwordResetTime}")
    int acceptTwoFactor(@Param("expected") User expected);

    @Update("UPDATE users SET passwordResetToken=#{token}, passwordResetTime=#{now} " +
            "WHERE id=#{expected.id} AND customerId=#{expected.customerId} " +
            "AND (passwordResetTime IS NULL OR passwordResetTime <= #{now} - 60000) " +
            "AND email IS NOT DISTINCT FROM #{expected.email} " +
            "AND password IS NOT DISTINCT FROM #{expected.password} " +
            "AND authToken IS NOT DISTINCT FROM #{expected.authToken} " +
            "AND authData IS NOT DISTINCT FROM #{expected.authData} " +
            "AND passwordReset IS NOT DISTINCT FROM #{expected.passwordReset} " +
            "AND passwordResetToken IS NOT DISTINCT FROM #{expected.passwordResetToken} " +
            "AND passwordResetTime IS NOT DISTINCT FROM #{expected.passwordResetTime}")
    int issuePasswordRecoveryToken(@Param("expected") User expected, @Param("token") String token, @Param("now") long now);

    @Update("UPDATE users SET password=#{newPasswordHash}, authToken=#{newAuthToken}, " +
            "passwordReset=false, passwordResetToken=NULL, passwordResetTime=NULL " +
            "WHERE id=#{expected.id} AND customerId=#{expected.customerId} AND passwordResetToken=#{expected.passwordResetToken} " +
            "AND ((passwordResetTime IS NOT NULL AND passwordResetTime > #{now} - 86400000) " +
            "OR (passwordResetTime IS NULL AND passwordReset=true))")
    int consumePasswordResetToken(@Param("expected") User expected, @Param("newPasswordHash") String newPasswordHash,
                                  @Param("newAuthToken") String newAuthToken, @Param("now") long now);

    default List<User> findAll(Integer customerId) {
        return withMemberships(listUsers(customerId, null));
    }

    User findFirstByRole(@Param("customerId") Integer customerId, @Param("roleId") Integer roleId);

    default List<User> findAllByFilter(Integer customerId, String value) {
        return value == null ? List.of() : withMemberships(listUsers(customerId, value));
    }

    default List<User> findAllWithOldPassword() {
        return withMemberships(listUsersWithOldPassword());
    }

    List<User> listUsers(@Param("customerId") Integer customerId, @Param("value") String value);

    List<User> listUsersWithOldPassword();

    record Membership(int userId, int id, String name, boolean configuration) {}

    List<Membership> findMemberships(@Param("ids") Integer[] ids);

    private List<User> withMemberships(List<User> users) {
        if (users.isEmpty()) return users;
        var byId = new HashMap<Integer, User>();
        for (User user : users) {
            byId.put(user.getId(), user);
            user.setGroups(new ArrayList<>());
            user.setConfigurations(new ArrayList<>());
        }
        for (Membership item : findMemberships(byId.keySet().toArray(Integer[]::new))) {
            User user = byId.get(item.userId());
            var target = item.configuration() ? user.getConfigurations() : user.getGroups();
            target.add(new LookupItem(item.id(), item.name()));
        }
        return users;
    }

    @Insert({"INSERT INTO users (login, email, name, password, customerId, userRoleId, " +
            "allDevicesAvailable, allConfigAvailable, passwordReset, authToken, " +
            "passwordResetToken, authData, twoFactorSecret, twoFactorAccepted, alertLevel) " +
            "VALUES (#{login}, #{email}, #{name}, #{password}, #{customerId}, #{userRole.id}, " +
            "#{allDevicesAvailable}, #{allConfigAvailable}, #{passwordReset}, #{authToken}, " +
            "#{passwordResetToken}, #{authData}, #{twoFactorSecret}, #{twoFactorAccepted}, #{alertLevel})"})
    @SelectKey( statement = "SELECT currval('users_id_seq')", keyColumn = "id", keyProperty = "id", before = false, resultType = int.class )
    void insert(User user);

    @Update({"UPDATE users " +
            "SET name = #{name}, login=#{login}, email=#{email}, userRoleId=#{userRole.id}, " +
            "allDevicesAvailable=#{allDevicesAvailable}, allConfigAvailable=#{allConfigAvailable}, " +
            "passwordReset=#{passwordReset}, authData=#{authData}, twoFactorSecret=#{twoFactorSecret}, " +
            "twoFactorAccepted=#{twoFactorAccepted}, alertLevel=#{alertLevel} " +
            "WHERE id=#{id}"})
    void updateUserMainDetails(User user);

    @Update({"UPDATE users SET password=#{password}, passwordReset=#{passwordReset}, " +
            "authToken=#{authToken}, passwordResetToken=#{passwordResetToken}, passwordResetTime=NULL, " +
            "twoFactorSecret=#{twoFactorSecret}, twoFactorAccepted=#{twoFactorAccepted} " +
            "WHERE id=#{id}"})
    void updatePassword(User user);

    @Update("UPDATE users SET password=#{newPasswordHash}, authToken=#{newAuthToken}, " +
            "passwordReset=false, passwordResetToken=NULL, passwordResetTime=NULL " +
            "WHERE id=#{expected.id} AND customerId=#{expected.customerId} " +
            "AND password IS NOT DISTINCT FROM #{expected.password} " +
            "AND authToken IS NOT DISTINCT FROM #{expected.authToken} " +
            "AND authData IS NOT DISTINCT FROM #{expected.authData} " +
            "AND passwordReset IS NOT DISTINCT FROM #{expected.passwordReset} " +
            "AND passwordResetToken IS NOT DISTINCT FROM #{expected.passwordResetToken} " +
            "AND passwordResetTime IS NOT DISTINCT FROM #{expected.passwordResetTime}")
    int changeOwnPassword(@Param("expected") User expected, @Param("newPasswordHash") String newPasswordHash,
                          @Param("newAuthToken") String newAuthToken);

    @Update({"UPDATE users SET password=#{newPassword}, passwordReset=#{passwordReset}, " +
            "authToken=#{authToken}, passwordResetToken=#{passwordResetToken}, passwordResetTime=NULL WHERE id=#{id}"})
    void setNewPassword(User user);

    @Update({"UPDATE users SET lastLoginFail=#{lastLoginFail} WHERE id=#{id}"})
    void setLoginFailTime(User user);

    @Update({"UPDATE users SET lastLoginFail=0"})
    void resetLoginFailTime();

    @Delete({"DELETE FROM users WHERE id=#{id} AND userRoleId <> 1"})
    void deleteUser(User user);

    List<UserRole> findAllUserRoles(@Param("includeSuperAdmin") boolean inludeSuperAdmin);

    // Permissions not selected here
    @Select("SELECT * FROM userRoles WHERE name = #{name}")
    UserRole findUserRoleByName(@Param("name") String name);

    @Delete({"DELETE FROM userDeviceGroupsAccess " +
            "WHERE userId=#{id} " +
            "AND groupId IN (SELECT groups.id FROM groups WHERE groups.customerId=#{customerId})"})
    void removeDeviceGroupsAccessByUserId(@Param("customerId") int customerId, @Param("id") Integer userId);

    void insertUserDeviceGroupsAccess(@Param("id") Integer userId, @Param("groups") List<Integer> groups);

    @Delete({"DELETE FROM userConfigurationAccess " +
            "WHERE userId=#{id} " +
            "AND configurationId IN (SELECT configurations.id FROM configurations WHERE configurations.customerId=#{customerId})"})
    void removeConfigurationAccessByUserId(@Param("customerId") int customerId, @Param("id") Integer userId);

    void insertUserConfigurationAccess(@Param("id") Integer userId, @Param("configurations") List<Integer> configurations);

    @Select("SELECT hintKey FROM userHints WHERE userId = #{id}")
    List<String> getShownHints(@Param("id") Integer userId);

    @Select("SELECT COUNT(*) FROM groups WHERE customerId = #{customerId} " +
            "AND id = ANY(#{ids,typeHandler=org.apache.ibatis.type.ArrayTypeHandler})")
    int countOwnedGroups(@Param("customerId") int customerId, @Param("ids") Integer[] ids);

    @Select("SELECT COUNT(*) FROM configurations WHERE customerId = #{customerId} " +
            "AND id = ANY(#{ids,typeHandler=org.apache.ibatis.type.ArrayTypeHandler})")
    int countOwnedConfigurations(@Param("customerId") int customerId, @Param("ids") Integer[] ids);

    @Select("SELECT EXISTS(SELECT 1 FROM userdevicegroupsaccess a INNER JOIN devicegroups g ON a.groupId = g.groupId " +
            "WHERE a.userId = #{userId} AND g.deviceId = #{deviceId})")
    Boolean hasDeviceAccess(@Param("userId") Integer userId, @Param("deviceId") Integer deviceId);

    @Insert("INSERT INTO userHints (userId, hintKey) VALUES (#{userId}, #{hintKey})")
    int insertShownHint(@Param("userId") Integer userId, @Param("hintKey") String hintKey);

    @Delete("DELETE FROM userHints WHERE userId = #{id}")
    int clearHintsHistory(@Param("id") Integer userId);

    @Insert("INSERT INTO userHints (userId, hintKey) SELECT #{id}, hintKey FROM userHintTypes")
    int insertHintsHistoryAll(@Param("id") Integer userId);

    // Default devices are created with the account: only the connected ones (lastUpdate > 0) count.
    // Devices available to the user: same rule as in device list queries
    @Select("SELECT EXISTS (SELECT 1 FROM users WHERE users.id = #{id} AND NOT users.onboardingCompleted " +
            "AND NOT EXISTS (SELECT 1 FROM devices WHERE devices.customerId = users.customerId AND devices.lastUpdate > 0 " +
            "AND (users.allDevicesAvailable OR EXISTS (SELECT 1 FROM deviceGroups " +
            "INNER JOIN userDeviceGroupsAccess access ON access.groupId = deviceGroups.groupId AND access.userId = users.id " +
            "WHERE deviceGroups.deviceId = devices.id))))")
    boolean isOnboardingRequired(@Param("id") int userId);

    @Update("UPDATE users SET onboardingCompleted = TRUE WHERE id = #{id}")
    int completeOnboarding(@Param("id") int userId);
}
