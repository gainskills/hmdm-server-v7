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

package com.hmdm.plugins.__PLUGIN_ID__.rest;

import com.hmdm.plugins.__PLUGIN_ID__.persistence.__PLUGIN_CLASS__SettingsDAO;
import com.hmdm.plugins.__PLUGIN_ID__.persistence.domain.__PLUGIN_CLASS__Settings;
import com.hmdm.rest.json.Response;
import com.hmdm.security.SecurityContext;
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
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import java.util.Optional;

/**
 * <p>A resource to be used for managing the <code>__PLUGIN_CLASS__</code> plugin settings for customer account associated
 * with current user.</p>
 */
@Singleton
@Path("/private/plugin-__PLUGIN_ID__/settings")
@Tag(name = "__PLUGIN_CLASS__ plugin settings")
public class __PLUGIN_CLASS__SettingsResource {

    private static final Logger logger = LoggerFactory.getLogger(__PLUGIN_CLASS__SettingsResource.class);

    private __PLUGIN_CLASS__SettingsDAO settingsDAO;

    /**
     * <p>A constructor required by Swagger.</p>
     */
    public __PLUGIN_CLASS__SettingsResource() {
    }

    /**
     * <p>Constructs new <code>__PLUGIN_CLASS__SettingsResource</code> instance. This implementation does nothing.</p>
     */
    @Inject
    public __PLUGIN_CLASS__SettingsResource(__PLUGIN_CLASS__SettingsDAO settingsDAO) {
        this.settingsDAO = settingsDAO;
    }

    /**
     * <p>Gets the plugin settings for customer account associated with current user. If there are none found in DB
     * then returns default ones.</p>
     *
     * @return plugin settings for current customer account.
     */
    @Operation(
            summary = "Get settings",
            description = "Gets the plugin settings for the current user. If there are none found in DB then returns default ones.",
            security = @SecurityRequirement(name = "Bearer Token"),
            responses = {
                    @ApiResponse(
                            responseCode = "200",
                            description = "OK",
                            content = @Content(
                                    mediaType = "application/json",
                                    schema = @Schema(implementation = __PLUGIN_CLASS__Settings.class)
                            )
                    )
            }
    )
    @GET
    @Produces(MediaType.APPLICATION_JSON)
    public Response getSettings() {
        if (!SecurityContext.get().hasPermission("plugin___PLUGIN_ID___settings_access")) {
            return Response.PERMISSION_DENIED();
        }
        return Response.OK(
                Optional.ofNullable(this.settingsDAO.getPluginSettings())
                        .orElse(new __PLUGIN_CLASS__Settings())
        );
    }

    /**
     * <p>Saves the plugin settings for customer account associated with current user.</p>
     *
     * @param settings plugin settings to be saved.
     */
    @Operation(
            summary = "Save settings",
            description = "Save the __PLUGIN_CLASS__ plugin settings",
            security = @SecurityRequirement(name = "Bearer Token"),
            responses = {
                    @ApiResponse(
                            responseCode = "200",
                            description = "OK"
                    )
            }
    )
    @PUT
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response saveSettings(__PLUGIN_CLASS__Settings settings) {
        if (!SecurityContext.get().hasPermission("plugin___PLUGIN_ID___settings_access")) {
            return Response.PERMISSION_DENIED();
        }
        try {
            this.settingsDAO.savePluginSettings(settings);
            return Response.OK();
        } catch (Exception e) {
            logger.error("Unexpected error when saving __PLUGIN_CLASS__ plugin settings", e);
            return Response.INTERNAL_ERROR();
        }
    }
}
