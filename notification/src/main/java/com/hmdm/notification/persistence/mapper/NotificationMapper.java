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

package com.hmdm.notification.persistence.mapper;

import com.hmdm.notification.persistence.domain.PushMessage;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * <p>An ORM mapper for <code>Notification</code> sub-system domain objects.</p>
 *
 * @author isv
 */
public interface NotificationMapper {

    @Select("SELECT pushMessages.* " +
            "FROM pendingPushes " +
            "INNER JOIN pushMessages ON pushMessages.id = pendingPushes.messageId " +
            "WHERE pushMessages.deviceId = (" +
            "  SELECT MIN(id) FROM (SELECT id FROM devices " +
            "    WHERE number = #{deviceNumber} OR oldNumber = #{deviceNumber} LIMIT 2" +
            "  ) candidates HAVING COUNT(*) = 1) " +
            "AND pendingPushes.status = 0 " +
            "ORDER BY pendingPushes.createTime ASC, pendingPushes.messageId FOR UPDATE OF pendingPushes")
    List<PushMessage> getPendingMessagesByNumber(@Param("deviceNumber") String deviceNumber);

    @Select("SELECT pushMessages.* " +
            "FROM pendingPushes " +
            "INNER JOIN pushMessages ON pushMessages.id = pendingPushes.messageId " +
            "WHERE pushMessages.deviceId = #{deviceId} " +
            "AND pendingPushes.status = 0 " +
            "ORDER BY pendingPushes.createTime ASC, pendingPushes.messageId FOR UPDATE OF pendingPushes")
    List<PushMessage> getPendingMessagesById(@Param("deviceId") int deviceId);

    void markMessagesAsDelivered(@Param("messageIds") List<Integer> messageIds);

    @Update("""
            UPDATE pendingPushes p SET status = 0, sendTime = NULL
            FROM pushMessages m
            WHERE p.messageId = m.id AND m.deviceId = #{deviceId} AND p.status = 1
              AND p.messageId = ANY(#{ids,typeHandler=org.apache.ibatis.type.ArrayTypeHandler})
            """)
    void restorePending(@Param("deviceId") int deviceId, @Param("ids") Integer[] ids);

    @Insert("INSERT INTO pushMessages (messageType, deviceId, payload) " +
            "VALUES (#{messageType}, #{deviceId}, #{payload})")
    @Options(useGeneratedKeys = true, keyColumn = "id", keyProperty = "id")
    void insertPushMessage(PushMessage message);

    @Insert("INSERT INTO pendingPushes (messageId, status, createTime) " +
            "VALUES (#{messageId}, 0, EXTRACT(EPOCH FROM NOW()) * 1000)")
    void insertPendingPush(int messageId);

    @Select("SELECT status FROM pendingPushes WHERE messageId = #{messageId}")
    Integer getDeliveryStatus(@Param("messageId") int messageId);

    @Delete("DELETE FROM pushMessages " +
            "WHERE EXISTS " +
            "(" +
            " SELECT 1 " +
            " FROM pendingPushes " +
            " WHERE pendingPushes.messageId = pushMessages.id " +
            " AND (" +
            "      pendingPushes.status = 0 AND pendingPushes.createTime <= EXTRACT(EPOCH FROM NOW()) * 1000 - #{d1}" +
            "      OR " +
            "      pendingPushes.status = 1 AND pendingPushes.sendTime IS NOT NULL AND pendingPushes.sendTime <= EXTRACT(EPOCH FROM NOW()) * 1000 - #{d2}" +
            "     )" +
            ")")
    void purgeMessages(@Param("d1") long nonDeliveredMessagesLifeSpan, @Param("d2") long deliveredMessagesLifeSpan);
}
