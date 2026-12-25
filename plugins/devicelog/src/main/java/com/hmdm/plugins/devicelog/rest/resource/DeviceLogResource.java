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

package com.hmdm.plugins.devicelog.rest.resource;

import com.hmdm.plugin.rest.json.LicenseResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import com.hmdm.persistence.UnsecureDAO;
import com.hmdm.persistence.domain.Device;
import com.hmdm.plugin.service.PluginStatusCache;
import com.hmdm.plugins.devicelog.model.DeviceLogRecord;
import com.hmdm.plugins.devicelog.persistence.DeviceLogDAO;
import com.hmdm.plugins.devicelog.rest.json.DeviceLogFilter;
import com.hmdm.rest.json.PaginatedData;
import com.hmdm.rest.json.Response;
import com.hmdm.security.SecurityContext;
import org.glassfish.jersey.media.multipart.ContentDisposition;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.StreamingOutput;
import java.io.IOException;
import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;


/**
 * <p>A resource to be used for accessing the data for <code>Device Log</code> records.</p>
 *
 * @author isv
 */
@Tag(name = "Device log plugin")
@Singleton
@Path("/private/plugin-devicelog")
public class DeviceLogResource {

    // A logging service
    private static final Logger logger  = LoggerFactory.getLogger(DeviceLogResource.class);

    /**
     * <p>An interface to device log records persistence layer.</p>
     */
    private DeviceLogDAO deviceLogDAO;

    private PluginStatusCache pluginStatusCache;

    /**
     * <p>An interface to persistence without security checks.</p>
     */
    private UnsecureDAO unsecureDAO;

    /**
     * <p>A constructor required by Swagger.</p>
     */
    public DeviceLogResource() {
        // Empty
    }

    /**
     * <p>Constructs new <code>DeviceLogResource</code> instance. This implementation does nothing.</p>
     */
    @Inject
    public DeviceLogResource(DeviceLogDAO deviceLogDAO,
                             PluginStatusCache pluginStatusCache,
                             UnsecureDAO unsecureDAO) {
        this.deviceLogDAO = deviceLogDAO;
        this.pluginStatusCache = pluginStatusCache;
        this.unsecureDAO = unsecureDAO;
    }

    /**
     * <p>Gets the list of device log records matching the specified filter.</p>
     *
     * @param filter a filter to be used for filtering the records.
     * @return a response with list of device log records matching the specified filter.
     */
    @Operation(
            summary = "Search logs",
            description = "Gets the list of log records matching the specified filter",
            security = @SecurityRequirement(name = "Bearer Token"),
            responses = {
                    @ApiResponse(
                            responseCode = "200",
                            description = "OK",
                            content = @Content(
                                    mediaType = "application/json",
                                    schema = @Schema(implementation = PaginatedData.class)
                            )
                    )
            }
    )
    @POST
    @Path("/search")
    @Produces(MediaType.APPLICATION_JSON)
    public Response getLogs(DeviceLogFilter filter) {
        if (!SecurityContext.get().hasPermission("plugin_devicelog_access")) {
            logger.error("Unauthorized attempt to get device logs by user " +
                    SecurityContext.get().getCurrentUserName());
            return Response.PERMISSION_DENIED();
        }
        try {
            List<DeviceLogRecord> records = this.deviceLogDAO.findAll(filter);
            long count = this.deviceLogDAO.countAll(filter);

            return Response.OK(new PaginatedData<>(records, count));
        } catch (Exception e) {
            logger.error("Failed to search the log records due to unexpected error. Filter: {}", filter, e);
            return Response.INTERNAL_ERROR();
        }
    }

    @Operation(
            summary = "Exports logs",
            description = "Export the list of log records matching the specified filter",
            security = @SecurityRequirement(name = "Bearer Token"),
            responses = {
                    @ApiResponse(
                            responseCode = "200",
                            description = "OK",
                            headers = {
                                    @Header(name = "Content-Type", description = "Content type of the exported data")
                            }
                    )
            }
    )
    @POST
    @Path("/export")
    @Produces(MediaType.APPLICATION_JSON)
    public jakarta.ws.rs.core.Response exportLogs(DeviceLogFilter filter) {
        if (!SecurityContext.get().hasPermission("plugin_devicelog_access")) {
            logger.error("Unauthorized attempt to get device logs by user " +
                    SecurityContext.get().getCurrentUserName());
            return jakarta.ws.rs.core.Response.status(403)
                    .header("X-HMDM-Permission-Denied", "1")
                    .build();
        }

        filter.setPageNum(1);
        if (filter.getPageSize() <= 0) {
            filter.setPageSize(500);
        }
        filter.setExport(true);

        ContentDisposition contentDisposition = ContentDisposition.type("attachment").fileName("logs.csv").creationDate(new Date()).build();

        DateFormat dateFormat = new SimpleDateFormat("dd/MM/yyyy HH:mm:ss.SSS");

        return jakarta.ws.rs.core.Response.ok((StreamingOutput) output -> {
            boolean stop = false;
            try {
                List<DeviceLogRecord> records = this.deviceLogDAO.findAll(filter);
                while (!stop && !records.isEmpty()) {
                    for (DeviceLogRecord log : records) {
                        try {
                            StringBuilder b = new StringBuilder();
                            b.append(escapeCsvCell(log.getDeviceNumber()));
                            b.append(",");
                            b.append(escapeCsvCell(dateFormat.format(new Date(log.getCreateTime()))));
                            b.append(",");
                            b.append(escapeCsvCell(log.getApplicationPkg()));
                            b.append(",");
                            b.append(escapeCsvCell(log.getSeverity() != null ? log.getSeverity().toString() : ""));
                            b.append(",");
                            b.append(escapeCsvCell(log.getMessage()));
                            b.append('\n');

                            output.write(b.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                        } catch (IOException e) {
                            logger.error("Failed to write log record {} to output stream. Stopping to export the " +
                                    "further log records.", log, e);
                            stop = true;
                            break;
                        }
                    }

                    if (!stop) {
                        output.flush();
                        filter.setPageNum(filter.getPageNum() + 1);
                        records = this.deviceLogDAO.findAll(filter);
                    }
                }
            } catch (Exception e) {
                logger.error("Failed to export the device log records due to unexpected error. Filter: {}", filter, e);
            }
        })
                .header("Cache-Control", "no-cache")
                .header( "Content-Type", "text/plain" )
                .header( "Content-Disposition", contentDisposition )
                .build();
    }

    /**
     * <p>Checks for valid license for a plugin</p>
     *
     * @return {@link LicenseResponse} indicating whether the license is valid .
     */
    @Operation(
            summary = "Checks for a plugin license",
            description = "Checks for valid license for a plugin",
            security = @SecurityRequirement(name = "Bearer Token"),
            responses = {
                    @ApiResponse(
                            responseCode = "200",
                            description = "OK",
                            content = @Content(
                                    mediaType = "application/json",
                                    schema = @Schema(implementation = LicenseResponse.class)
                            )
                    )
            }
    )
    @GET
    @Path("/license")
    @Produces(MediaType.APPLICATION_JSON)
    public Response license() {
        return Response.OK(LicenseResponse.genericValidResponse());
    }

    static String escapeCsvCell(String value) {
        if (value == null) {
            return "";
        }
        String sanitized = value;
        if (!sanitized.isEmpty()) {
            char first = sanitized.charAt(0);
            if (first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r') {
                sanitized = "'" + sanitized;
            }
        }
        if (sanitized.indexOf(',') >= 0 || sanitized.indexOf('"') >= 0
                || sanitized.indexOf('\n') >= 0 || sanitized.indexOf('\r') >= 0) {
            return "\"" + sanitized.replace("\"", "\"\"") + "\"";
        }
        return sanitized;
    }

}
