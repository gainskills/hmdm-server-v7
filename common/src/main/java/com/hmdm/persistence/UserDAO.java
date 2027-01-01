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
import jakarta.inject.Named;

import com.google.inject.Singleton;
import org.mybatis.guice.transactional.Transactional;
import com.hmdm.persistence.domain.User;
import com.hmdm.persistence.domain.UserRole;
import com.hmdm.persistence.mapper.UserMapper;
import com.hmdm.rest.json.LookupItem;
import com.hmdm.security.SecurityContext;
import com.hmdm.security.SecurityException;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

@Singleton
public class UserDAO extends AbstractDAO<User> {
    private final UserMapper mapper;
    private final int orgAdminRoleId;

    @Inject
    public UserDAO(UserMapper mapper, @Named("role.orgadmin.id") int orgAdminRoleId) {
        this.mapper = mapper;
        this.orgAdminRoleId = orgAdminRoleId;
    }

    public User findByLoginOrEmail( String login ) {
        return getSingleRecord(() -> {
            User user = mapper.findByLogin(login);
            if (user == null) {
                user = mapper.findByEmail(login);
            }
            return user;
        }, SecurityException::onUserAccessViolation);
    }

    public User getUserDetails( int id ) {
        return getSingleRecord(() -> mapper.findById( id ), SecurityException::onUserAccessViolation);
    }


    @Transactional
    public void updatePassword(User user ) {
        updateRecord(user, this.mapper::findById, this.mapper::updatePassword, SecurityException::onUserAccessViolation);
    }

    @Transactional
    public boolean changeOwnPassword(User expected, String newPasswordHash, String newAuthToken) {
        User actor = SecurityContext.get().getCurrentUser().orElseThrow(SecurityException::onAnonymousAccess);
        if (!actor.getId().equals(expected.getId()) || actor.getCustomerId() != expected.getCustomerId()) {
            throw SecurityException.onUserAccessViolation(expected);
        }
        if (mapper.changeOwnPassword(expected, newPasswordHash, newAuthToken) != 1) return false;
        expected.setPassword(newPasswordHash);
        expected.setAuthToken(newAuthToken);
        expected.setPasswordReset(false);
        expected.setPasswordResetToken(null);
        expected.setPasswordResetTime(null);
        return true;
    }

    @Transactional
    public void updateContactDetails(User user) {
        updateRecord(user, this.mapper::findById, u -> {
            if (this.mapper.updateContactDetails(u) != 1) {
                throw SecurityException.onUserAccessViolation(u);
            }
        }, SecurityException::onUserAccessViolation);
    }

    @Transactional
    public void updatePasswordBySuperAdmin(User user ) {
        if (SecurityContext.get().isSuperAdmin()) {
            this.mapper.setNewPassword(user);
        } else {
            throw new IllegalArgumentException("Super-admin is allowed only");
        }
    }

    /**
     * UNSECURE! Should be called by super-admin or admin only!
     * Make sure permissions are checked before calling this method
     * @param user
     */

    @Transactional
    public void insert(User user) {
        List<Integer> groupIds = !user.isAllDevicesAvailable()
                ? validateOwnedGroupIds(user.getCustomerId(), user.getGroups())
                : null;
        List<Integer> configIds = !user.isAllConfigAvailable()
                ? validateOwnedConfigurationIds(user.getCustomerId(), user.getConfigurations())
                : null;
        this.mapper.insert(user);
        if (groupIds != null && !groupIds.isEmpty()) {
            this.mapper.insertUserDeviceGroupsAccess(user.getId(), groupIds);
        }
        if (configIds != null && !configIds.isEmpty()) {
            this.mapper.insertUserConfigurationAccess(user.getId(), configIds);
        }
    }

    public List<User> findAllUsers() {
        return getList(this.mapper::findAll);
    }

    public List<User> findAllUsers(String value) {
        return getList(customerId -> this.mapper.findAllByFilter(customerId, value));
    }

    @Transactional
    public void updateUserMainDetails(User user) {
        updateUserMainDetails(user, true);
    }

    @Transactional
    public void updateUserMainDetails(User user, boolean updateAccess) {
        updateRecord(user, this.mapper::findById, u -> {
            List<Integer> groupIds = null;
            List<Integer> configIds = null;
            if (updateAccess) {
                if (!u.isAllDevicesAvailable()) {
                    groupIds = validateOwnedGroupIds(u.getCustomerId(), u.getGroups());
                }
                if (!u.isAllConfigAvailable()) {
                    configIds = validateOwnedConfigurationIds(u.getCustomerId(), u.getConfigurations());
                }
            }
            this.mapper.updateUserMainDetails(u);
            if (updateAccess) {
                this.mapper.removeDeviceGroupsAccessByUserId(u.getCustomerId(), u.getId());
                if (groupIds != null && !groupIds.isEmpty()) {
                    this.mapper.insertUserDeviceGroupsAccess(u.getId(), groupIds);
                }
                this.mapper.removeConfigurationAccessByUserId(u.getCustomerId(), u.getId());
                if (configIds != null && !configIds.isEmpty()) {
                    this.mapper.insertUserConfigurationAccess(u.getId(), configIds);
                }
            }
        }, SecurityException::onUserAccessViolation);
    }

    private List<Integer> validateOwnedGroupIds(int customerId, List<LookupItem> groups) {
        if (groups == null || groups.isEmpty()) {
            return null;
        }
        Set<Integer> ids = new LinkedHashSet<>();
        for (LookupItem item : groups) {
            if (item == null || item.getId() <= 0) {
                throw SecurityException.onCustomerDataAccessViolation(0, "group");
            }
            ids.add(item.getId());
        }
        if (this.mapper.countOwnedGroups(customerId, ids.toArray(Integer[]::new)) != ids.size()) {
            throw SecurityException.onCustomerDataAccessViolation(customerId, 0, "group");
        }
        return new ArrayList<>(ids);
    }

    private List<Integer> validateOwnedConfigurationIds(int customerId, List<LookupItem> configs) {
        if (configs == null || configs.isEmpty()) {
            return null;
        }
        Set<Integer> ids = new LinkedHashSet<>();
        for (LookupItem item : configs) {
            if (item == null || item.getId() <= 0) {
                throw SecurityException.onConfigurationAccessViolation(0);
            }
            ids.add(item.getId());
        }
        if (this.mapper.countOwnedConfigurations(customerId, ids.toArray(Integer[]::new)) != ids.size()) {
            throw SecurityException.onCustomerDataAccessViolation(customerId, 0, "configuration");
        }
        return new ArrayList<>(ids);
    }

    public void deleteUser(int id) {
        SecurityContext.get().getCurrentUser().ifPresent(current -> {
            if (current.getId() == id) {
                throw new IllegalArgumentException("Can't remove self");
            } else {
                updateById(id, mapper::findById, this.mapper::deleteUser, SecurityException::onUserAccessViolation);
            }
        });
    }

    // Plain fields only, no permissions, groups and configurations
    public User findOrgAdminLite(Integer id) {
        return mapper.findFirstByRole(id, this.orgAdminRoleId);
    }

    public User findOrgAdmin(Integer id) {
        return mapper.findAll(id).stream().filter(u -> u.getUserRole().getId() == this.orgAdminRoleId).findFirst().orElse(null);
    }

    public boolean isOrgAdmin(User user) {
        return user.getUserRole().getId() == this.orgAdminRoleId;
    }

    /**
     * <p>Checks if the current user may save the specified user account with its role. A super-admin may do anything;
     * other users may only assign roles available to non-super-admins and may not modify a super-admin account.</p>
     *
     * @param user a user account to be saved (usually received from the client).
     * @return <code>true</code> if saving is allowed; <code>false</code> otherwise.
     */
    public boolean isRoleAssignmentAllowed(User user) {
        if (SecurityContext.get().isSuperAdmin()) {
            return true;
        }
        // The role is verified by ID against the roles from the database, not by the role data from the client
        UserRole role = user.getUserRole();
        if (role == null || role.getId() == null ||
                mapper.findAllUserRoles(false).stream().noneMatch(r -> role.getId().equals(r.getId()) && !r.isSuperAdmin())) {
            return false;
        }
        // A super-admin account can't be modified by other users
        if (user.getId() != null) {
            User dbUser = mapper.findById(user.getId());
            if (dbUser != null && dbUser.getUserRole() != null && dbUser.getUserRole().isSuperAdmin()) {
                return false;
            }
        }
        return true;
    }

    public List<UserRole> findAllUserRoles() {
        return SecurityContext.get().getCurrentUser()
                .map(u -> mapper.findAllUserRoles(u.getUserRole().isSuperAdmin()))
                .orElse(new ArrayList<>());
    }

    public List<User> findAllCustomerUsers(int customerId) {
        if (SecurityContext.get().isSuperAdmin()) {
            return this.mapper.findAll(customerId);
        } else {
            throw new IllegalArgumentException("Super-admin is allowed only");
        }
    }

    /**
     * <p>Gets the list of identifiers for hints already show to current user.</p>
     *
     * @return a list of shown hint identifiers.
     */
    public List<String> getShownHints() {
        return SecurityContext.get().getCurrentUser()
                .map(user -> this.mapper.getShownHints(user.getId()))
                .orElseThrow(SecurityException::onAnonymousAccess);
    }

    /**
     * <p>Marks specified hint as shown to current user.</p>
     *
     * @param hintKey an identifier of the hint.
     */
    public void onHintShown(String hintKey) {
        SecurityContext.get().getCurrentUser()
                .map(user -> this.mapper.insertShownHint(user.getId(), hintKey))
                .orElseThrow(SecurityException::onAnonymousAccess);
    }

    /**
     * <p>Clears the list of identifiers for hints already show to current user.</p>
     */
    public void enableHints() {
        SecurityContext.get().getCurrentUser()
                .map(user -> this.mapper.clearHintsHistory(user.getId()))
                .orElseThrow(SecurityException::onAnonymousAccess);
    }

    /**
     * <p>Clears the list of identifiers for hints already show to current user.</p>
     */
    @Transactional
    public void disableHints() {
        SecurityContext.get().getCurrentUser()
                .map(user -> {
                    this.mapper.clearHintsHistory(user.getId());
                    this.mapper.insertHintsHistoryAll(user.getId());
                    return Optional.empty();
                })
                .orElseThrow(SecurityException::onAnonymousAccess);
    }

    /**
     * <p>Checks if the onboarding wizard should be opened for the current user: none of the devices
     * available to the user has ever connected to the server, and the user didn't refuse the wizard.</p>
     */
    public boolean isOnboardingRequired() {
        return SecurityContext.get().getCurrentUser()
                .map(user -> this.mapper.isOnboardingRequired(user.getId()))
                .orElse(false);
    }

    /**
     * <p>Remembers that the current user refused the onboarding wizard ("don't open again").</p>
     */
    public void completeOnboarding() {
        SecurityContext.get().getCurrentUser()
                .ifPresent(user -> this.mapper.completeOnboarding(user.getId()));
    }
}
