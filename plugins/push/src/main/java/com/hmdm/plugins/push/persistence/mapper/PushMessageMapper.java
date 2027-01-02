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

package com.hmdm.plugins.push.persistence.mapper;

import com.hmdm.plugins.push.persistence.domain.PluginPushMessage;
import com.hmdm.plugins.push.persistence.domain.PushRetentionSettings;
import com.hmdm.plugins.push.rest.json.PushMessageFilter;
import org.apache.ibatis.annotations.*;

import java.util.List;

/**
 * <p>An ORM mapper for {@link PluginPushMessage} domain objects.</p>
 *
 * @author seva
 */
public interface PushMessageMapper {

    @Select("SELECT customerId, autoCleanup, retentionDays FROM plugin_push_settings WHERE customerId = #{customerId}")
    PushRetentionSettings getRetentionSettings(@Param("customerId") int customerId);

    @Insert("INSERT INTO plugin_push_settings(customerId, autoCleanup, retentionDays) " +
            "VALUES(#{customerId}, #{autoCleanup}, #{retentionDays}) ON CONFLICT(customerId) DO UPDATE " +
            "SET autoCleanup = EXCLUDED.autoCleanup, retentionDays = EXCLUDED.retentionDays")
    void saveRetentionSettings(PushRetentionSettings settings);

    @Select("SELECT customerId FROM plugin_push_settings WHERE autoCleanup = TRUE AND customerId > #{after} " +
            "ORDER BY customerId LIMIT #{limit}")
    List<Integer> findEnabledRetentionTenants(@Param("after") int after, @Param("limit") int limit);

    int deleteHistoryBatch(@Param("customerId") int customerId, @Param("cutoff") long cutoff, @Param("limit") int limit);

    int deleteAccessibleHistoryBatch(@Param("customerId") int customerId, @Param("userId") int userId,
                                     @Param("cutoff") long cutoff, @Param("limit") int limit);

    @Insert("INSERT INTO plugin_push_messages " +
            "(customerId, deviceId, ts, messageType, payload) " +
            "VALUES " +
            "(#{customerId}, #{deviceId}, #{ts}, #{messageType}, #{payload})"
    )
    @SelectKey( statement = "SELECT currval('plugin_push_messages_id_seq')",
            keyColumn = "id", keyProperty = "id", before = false, resultType = int.class )
    int insertMessage(PluginPushMessage msg);

    @Delete("DELETE FROM plugin_push_messages WHERE id = #{id} AND customerId = #{customerId}")
    void deleteMessage(@Param("id") int id, @Param("customerId") int customerId);

    void deleteAccessibleMessage(@Param("id") int id, @Param("customerId") int customerId, @Param("userId") int userId);

    void purgeOldMessages(@Param("ts") long ts, @Param("customerId") int customerId);

    void purgeAccessibleOldMessages(@Param("ts") long ts, @Param("customerId") int customerId, @Param("userId") int userId);

    List<PluginPushMessage> findAllMessages(PushMessageFilter filter);

    long countAll(PushMessageFilter filter);
}
