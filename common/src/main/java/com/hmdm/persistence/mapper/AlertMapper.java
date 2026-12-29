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
import com.hmdm.persistence.domain.Alert;
import com.hmdm.rest.json.AlertFilter;
import org.apache.ibatis.annotations.*;
import org.apache.ibatis.cursor.Cursor;

import java.util.List;

/**
 * <p>An ORM mapper for {@link Alert} domain object.</p>
 *
 * @author isv
 */
public interface AlertMapper {

    List<Alert> findAll(AlertFilter filter);

    Cursor<Alert> exportAlerts(AlertFilter filter);

    long countAll(AlertFilter filter);

    int insertRecord(@Param("alert") Alert alert);

    @org.apache.ibatis.annotations.Select("SELECT to_regclass('plugin_devicelog_settings') IS NOT NULL")
    boolean hasDeviceLogSettingsTable();

    /**
     * <p>Deletes alerts older than number of days configured in customer's profile.</p>
     *
     * @return a number of deleted records.
     */
    @Delete("DELETE FROM alerts " +
            "WHERE customerId = #{customerId} " +
            "  AND createTime < (SELECT EXTRACT(EPOCH FROM DATE_TRUNC('day', NOW() - (pds.logsPreservePeriod || ' day')::INTERVAL)) * 1000 " +
            "                    FROM plugin_devicelog_settings pds " +
            "                    WHERE pds.customerId = #{customerId})")
    int purgeRecords(@Param("customerId") int customerId);

    @Delete("DELETE FROM alerts " +
            "WHERE customerId = #{customerId} " +
            "  AND createTime < EXTRACT(EPOCH FROM DATE_TRUNC('day', NOW() - (#{days} || ' day')::INTERVAL)) * 1000")
    int purgeRecordsOlderThanDays(@Param("customerId") int customerId, @Param("days") int days);
}
