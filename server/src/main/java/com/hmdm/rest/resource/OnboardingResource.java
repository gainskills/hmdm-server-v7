/*
 *
 * Headwind MDM: Open Source Android MDM Software
 * https://h-mdm.com
 *
 * Copyright (C) 2026 Headwind Solutions LLC (http://h-sms.com)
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

import com.hmdm.persistence.ConfigurationDAO;
import com.hmdm.persistence.UnsecureDAO;
import com.hmdm.persistence.UserDAO;
import com.hmdm.rest.json.OnboardingState;
import com.hmdm.rest.json.Response;
import com.hmdm.security.SecurityContext;
import com.hmdm.util.UpdateSettings;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>A resource tracking the onboarding wizard, which is offered at login to a user having no devices.</p>
 */
@Tag(name = "Onboarding")
@SecurityRequirement(name = "Bearer Token")
@Singleton
@Path("/private/onboarding")
public class OnboardingResource {

    private static final Logger logger = LoggerFactory.getLogger(OnboardingResource.class);

    private UserDAO userDAO;
    private UnsecureDAO unsecureDAO;
    private ConfigurationDAO configurationDAO;

    /**
     * <p>A constructor required by Swagger.</p>
     */
    public OnboardingResource() {
    }

    @Inject
    public OnboardingResource(UserDAO userDAO, UnsecureDAO unsecureDAO, ConfigurationDAO configurationDAO) {
        this.userDAO = userDAO;
        this.unsecureDAO = unsecureDAO;
        this.configurationDAO = configurationDAO;
    }

    // =================================================================================================================
    @Operation(
            summary = "Get onboarding state",
            description = "Tells if the onboarding wizard should be opened for the current user, and which configurations it sets up"
    )
    @ApiResponse(
            responseCode = "200",
            content = @Content(schema = @Schema(implementation = OnboardingState.class))
    )
    @GET
    @Produces(MediaType.APPLICATION_JSON)
    public Response getState() {
        try {
            // The super-admin of a multi-tenant server manages tenants, not devices
            boolean tenantManager = SecurityContext.get().isSuperAdmin() && !unsecureDAO.isSingleCustomer();
            // The wizard changes a configuration and assigns it to devices
            boolean required = !tenantManager && canOnboard() && userDAO.isOnboardingRequired();
            // Same edition check as in the usage statistics (StatsSender)
            boolean community = UpdateSettings.WEB_UPDATE_USERNAME == null;
            return Response.OK(new OnboardingState(required, community, configurationDAO.getWizardConfigurations()));
        } catch (Exception e) {
            logger.error("Unexpected error while getting the onboarding state", e);
            return Response.INTERNAL_ERROR();
        }
    }

    // =================================================================================================================
    @Operation(
            summary = "Complete onboarding",
            description = "Remembers that the onboarding wizard should not be opened at login of the current user any more"
    )
    @ApiResponse(
            responseCode = "200",
            content = @Content(schema = @Schema(implementation = Response.class))
    )
    @POST
    @Path("/complete")
    @Produces(MediaType.APPLICATION_JSON)
    public Response complete() {
        if (!canOnboard()) {
            logger.error("Unauthorized attempt to complete the onboarding by user {}",
                    SecurityContext.get().getCurrentUserName());
            return Response.PERMISSION_DENIED();
        }
        try {
            userDAO.completeOnboarding();
            return Response.OK();
        } catch (Exception e) {
            logger.error("Unexpected error while completing the onboarding", e);
            return Response.INTERNAL_ERROR();
        }
    }

    private boolean canOnboard() {
        return SecurityContext.get().hasPermission("configurations") &&
                SecurityContext.get().hasPermission("edit_devices");
    }
}
