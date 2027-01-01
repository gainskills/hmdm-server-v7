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

package com.hmdm.rest.resource;

import com.hmdm.persistence.DeviceDAO;
import com.hmdm.persistence.mapper.DeviceMapper.DashboardCounts;
import com.hmdm.rest.json.Response;
import com.hmdm.rest.json.SummaryResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;

@Tag(name = "Summary")
@SecurityRequirement(name = "Bearer Token")
@Singleton
@Path("/private/summary")
public class SummaryResource {

    private static final Logger log = LoggerFactory.getLogger(SummaryResource.class);

    private DeviceDAO deviceDAO;

    /**
     * <p>A constructor required by Swagger.</p>
     */
    public SummaryResource() {
    }

    @Inject
    public SummaryResource(DeviceDAO deviceDAO) {
        this.deviceDAO = deviceDAO;
    }

    // =================================================================================================================
    @Operation(
            summary = "Get device statistics",
            description = "Get statistics of device enrollment"
    )
    @ApiResponse(
            responseCode = "200",
            content = @Content(schema = @Schema(implementation = SummaryResponse.class))
    )
    @GET
    @Path("/devices")
    @Produces(MediaType.APPLICATION_JSON)
    public Response getDeviceStats() {
        SummaryResponse summaryResponse = new SummaryResponse();

        // Check before reading counts so a job finishing mid-query still triggers a fresh snapshot.
        summaryResponse.setStatusRefreshPending(deviceDAO.isStatusRefreshPending());
        var dashboard = deviceDAO.getDashboard();
        if (dashboard == null) {
            log.error("Failed to get device status statistics!");
            return Response.INTERNAL_ERROR();
        }

        summaryResponse.setInstallSummary(dashboard.installSummary());
        summaryResponse.setStatusSummary(dashboard.statusSummary());
        summaryResponse.setDevicesTotal(dashboard.counts().total());
        summaryResponse.setDevicesEnrolled(dashboard.counts().enrolled());
        summaryResponse.setDevicesEnrolledLastMonth(dashboard.counts().recent());
        summaryResponse.setDevicesEnrolledMonthly(dashboard.monthly());

        var configs = dashboard.configurations();
        summaryResponse.setTopConfigs(configs.stream().map(DashboardCounts::name).toList());
        summaryResponse.setStatusOfflineByConfig(configs.stream().map(DashboardCounts::offline).toList());
        summaryResponse.setStatusIdleByConfig(configs.stream().map(DashboardCounts::idle).toList());
        summaryResponse.setStatusOnlineByConfig(configs.stream().map(DashboardCounts::online).toList());
        summaryResponse.setAppFailureByConfig(configs.stream().map(DashboardCounts::failure).toList());
        summaryResponse.setAppMismatchByConfig(configs.stream().map(DashboardCounts::mismatch).toList());
        summaryResponse.setAppSuccessByConfig(configs.stream().map(DashboardCounts::success).toList());

        return Response.OK(summaryResponse);
    }

}
