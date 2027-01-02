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

package com.hmdm.plugins.push.persistence;

import static com.hmdm.util.StringUtil.normalizeLikeFilter;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.hmdm.persistence.AbstractDAO;
import com.hmdm.plugins.push.persistence.domain.PluginPushMessage;
import com.hmdm.plugins.push.persistence.domain.PushRetentionSettings;
import com.hmdm.persistence.domain.User;
import com.hmdm.security.SecurityException;
import com.hmdm.plugins.push.persistence.mapper.PushMessageMapper;
import com.hmdm.plugins.push.rest.json.PushMessageFilter;
import com.hmdm.security.SecurityContext;
import org.mybatis.guice.transactional.Transactional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * <p>A DAO for {@link PluginPushMessage} domain objects.</p>
 *
 * @author isv
 */
@Singleton
public class PushDAO extends AbstractDAO<PluginPushMessage> {

    private static final Logger logger = LoggerFactory.getLogger(PushDAO.class);

    /**
     * <p>An interface to persistence layer.</p>
     */
    private final PushMessageMapper pushMessageMapper;

    /**
     * <p>Constructs new <code>PushDAO</code> instance. This implementation does nothing.</p>
     */
    @Inject
    public PushDAO(PushMessageMapper pushMessageMapper) {
        this.pushMessageMapper = pushMessageMapper;
    }


    /**
     * <p>Finds the message records matching the specified filter.</p>
     *
     * @param filter a filter used to narrowing down the search results.
     * @return a list of message records matching the specified filter.
     */
    @Transactional
    public List<PluginPushMessage> findAll(PushMessageFilter filter) {
        prepareFilter(filter);

        final List<PluginPushMessage> result = this.getListWithCurrentUser(currentUser -> {
            filter.setCustomerId(currentUser.getCustomerId());
            filter.setUserId(currentUser.getId());
            return this.pushMessageMapper.findAllMessages(filter);
        });

        return new ArrayList<>(result);
    }

    /**
     * <p>Counts the message records matching the specified filter.</p>
     *
     * @param filter a filter used to narrowing down the search results.
     * @return a number of message records matching the specified filter.
     */
    public long countAll(PushMessageFilter filter) {
        prepareFilter(filter);
        return SecurityContext.get().getCurrentUser()
                .map(user -> {
                    filter.setCustomerId(user.getCustomerId());
                    filter.setUserId(user.getId());
                    return this.pushMessageMapper.countAll(filter);
                })
                .orElse(0L);
    }

    /**
     * <p>Inserts the specified message into underlying persistent data store.</p>
     *
     * @param message message to insert
     */
    public void insertMessage(PluginPushMessage message) {
        SecurityContext.get().getCurrentUser().ifPresent(user -> {
            message.setCustomerId(user.getCustomerId());
            this.pushMessageMapper.insertMessage(message);
        });
    }

    /**
     * <p>Inserts the specified message into underlying persistent data store.</p>
     *
     * @param message message to insert
     */
    public void insertRawMessage(PluginPushMessage message) {
        this.pushMessageMapper.insertMessage(message);
    }

    /**
     * <p>Deletes the message</p>
     *
     * @param id message identifier
     */
    public void deleteMessage(int id) {
        SecurityContext.get().getCurrentUser().ifPresent(user -> {
            this.pushMessageMapper.deleteAccessibleMessage(id, user.getCustomerId(), user.getId());
        });
    }

    /**
     * <p>Purges old messages</p>
     *
     * @param days age of messages in days
     */
    public void purgeOldMessages(int days) {
        if (days < 0) {
            throw new IllegalArgumentException("days must be >= 0");
        }
        SecurityContext.get().getCurrentUser().ifPresent(user -> {
            long ts = 0;
            if (days > 0) {
                ts = System.currentTimeMillis() - days * 86400000L;
            }
            this.pushMessageMapper.purgeAccessibleOldMessages(ts, user.getCustomerId(), user.getId());
        });
    }

    public PushRetentionSettings getRetentionSettings() {
        User user = requireUser();
        if (!SecurityContext.get().hasPermission("plugin_push_delete")
                && !SecurityContext.get().hasPermission("plugin_push_send")) {
            throw SecurityException.onCustomerDataAccessViolation(0, "push");
        }
        return getRetentionSettings(user.getCustomerId());
    }

    /** Explicit system read: never depends on an authenticated worker. Missing means off. */
    public PushRetentionSettings getRetentionSettings(int customerId) {
        PushRetentionSettings settings = pushMessageMapper.getRetentionSettings(customerId);
        if (settings == null) {
            settings = new PushRetentionSettings();
            settings.setCustomerId(customerId);
        }
        return settings;
    }

    @Transactional
    public void saveRetentionSettings(PushRetentionSettings settings) {
        User user = requireDeleteUser();
        if (!user.isSuperAdmin() && !user.isAllDevicesAvailable()) {
            throw SecurityException.onCustomerDataAccessViolation(0, "push");
        }
        if (settings == null
                || (settings.isAutoCleanup() && settings.getRetentionDays() == null)
                || (settings.getRetentionDays() != null && settings.getRetentionDays() <= 0)) {
            throw new IllegalArgumentException("Retention days must be positive");
        }
        settings.setCustomerId(user.getCustomerId());
        pushMessageMapper.saveRetentionSettings(settings);
    }

    public List<Integer> findEnabledRetentionTenants(int after, int limit) {
        if (limit < 1 || limit > 100) throw new IllegalArgumentException("Invalid tenant page size");
        return pushMessageMapper.findEnabledRetentionTenants(after, limit);
    }

    /** One finite transaction. The caller owns run budgets, policy rechecks and partial progress. */
    @Transactional
    public int deleteHistoryBatch(int customerId, long cutoff, int limit) {
        checkBatch(customerId, limit);
        return pushMessageMapper.deleteHistoryBatch(customerId, cutoff, limit);
    }

    @Transactional
    public int deleteAccessibleHistoryBatch(int customerId, int userId, long cutoff, int limit) {
        checkBatch(customerId, limit);
        return pushMessageMapper.deleteAccessibleHistoryBatch(customerId, userId, cutoff, limit);
    }

    /** Not transactional across the run: each intercepted batch commits independently. */
    public Map<String, Object> purgeHistory(int days) {
        if (days <= 0) throw new IllegalArgumentException("days must be positive");
        User user = requireDeleteUser();
        long cutoff = System.currentTimeMillis() - days * 86400000L;
        int deleted = 0;
        boolean limitReached = false;
        try {
            for (int batch = 0; batch < 100; batch++) {
                if (Thread.currentThread().isInterrupted()) throw new IllegalStateException("Cleanup interrupted");
                int count = deleteAccessibleHistoryBatch(user.getCustomerId(), user.getId(), cutoff, 500);
                deleted += count;
                if (count < 500) break;
                limitReached = batch == 99;
            }
            LoggerFactory.getLogger("AuditLogger").info(
                    "Push cleanup actorId={} customerId={} cutoff={} deletedCount={} limitReached={} outcome=success",
                    user.getId(), user.getCustomerId(), cutoff, deleted, limitReached);
            return Map.of("deletedCount", deleted, "limitReached", limitReached);
        } catch (RuntimeException e) {
            LoggerFactory.getLogger("AuditLogger").warn(
                    "Push cleanup actorId={} customerId={} cutoff={} deletedCount={} outcome=failed",
                    user.getId(), user.getCustomerId(), cutoff, deleted);
            // Do not expose database exceptions (which can contain record content) in responses or logs.
            throw new CleanupFailure(deleted);
        }
    }

    public static class CleanupFailure extends RuntimeException {
        private final int deletedCount;
        public CleanupFailure(int deletedCount) { super("Push cleanup failed"); this.deletedCount = deletedCount; }
        public Map<String, Object> getProgress() {
            return Map.of("deletedCount", deletedCount, "limitReached", false, "partialProgress", deletedCount > 0);
        }
    }

    private static void checkBatch(int customerId, int limit) {
        if (customerId <= 0 || limit <= 0 || limit > 500) throw new IllegalArgumentException("Invalid cleanup batch");
    }

    private static User requireUser() {
        if (SecurityContext.get() == null) throw SecurityException.onCustomerDataAccessViolation(0, "push");
        return SecurityContext.get().getCurrentUser()
                .orElseThrow(() -> SecurityException.onCustomerDataAccessViolation(0, "push"));
    }

    private static User requireDeleteUser() {
        User user = requireUser();
        if (!SecurityContext.get().hasPermission("plugin_push_delete")) {
            throw SecurityException.onCustomerDataAccessViolation(0, "push");
        }
        return user;
    }

    /**
     * <p>Prepares the filter for usage by mapper.</p>
     *
     * @param filter a filter provided by request.
     */
    private static void prepareFilter(PushMessageFilter filter) {
        filter.setDeviceFilter(normalizeLikeFilter(filter.getDeviceFilter()));
        filter.setMessageFilter(normalizeLikeFilter(filter.getMessageFilter()));
    }
}
