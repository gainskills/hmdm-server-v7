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

import com.hmdm.plugin.rest.json.LicenseResponse;
import com.hmdm.plugins.__PLUGIN_ID__.persistence.__PLUGIN_CLASS__DAO;
import com.hmdm.rest.json.Response;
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
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

/**
 * <p>A resource to be used for the <code>__PLUGIN_CLASS__</code> plugin functions.</p>
 *
 * <p>This is a stub. Implement the plugin REST methods here.</p>
 */
@Singleton
@Path("/private/plugin-__PLUGIN_ID__")
@Tag(name = "__PLUGIN_CLASS__ plugin")
public class __PLUGIN_CLASS__Resource {

    private static final Logger logger = LoggerFactory.getLogger(__PLUGIN_CLASS__Resource.class);

    // To check the license signature, uncomment this key and the code in license()
    // private static final String PUBLIC_KEY = "";

    private __PLUGIN_CLASS__DAO __PLUGIN_ID__DAO;

    // private LicenseDAO licenseDAO;

    /**
     * <p>A constructor required by Swagger.</p>
     */
    public __PLUGIN_CLASS__Resource() {
    }

    /**
     * <p>Constructs new <code>__PLUGIN_CLASS__Resource</code> instance. This implementation does nothing.</p>
     */
    @Inject
    public __PLUGIN_CLASS__Resource(__PLUGIN_CLASS__DAO __PLUGIN_ID__DAO
                        /*, LicenseDAO licenseDAO */) {
        this.__PLUGIN_ID__DAO = __PLUGIN_ID__DAO;
        // this.licenseDAO = licenseDAO;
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
        // The plugin doesn't require a license
        return Response.OK(LicenseResponse.genericValidResponse());

        // To check the license, use the following code
        // (imports: com.hmdm.plugin.persistence.LicenseDAO, com.hmdm.plugin.persistence.domain.License,
        // com.hmdm.plugin.service.Ed25519Verifier, com.hmdm.plugins.__PLUGIN_ID__.__PLUGIN_CLASS__PluginConfigurationImpl)
        /*
        License license = licenseDAO.getForPlugin(__PLUGIN_CLASS__PluginConfigurationImpl.PLUGIN_ID);
        LicenseResponse licenseResponse = new LicenseResponse();
        if (license != null) {
            // Check signature
            try {
                if (Ed25519Verifier.verify(license.getLicense(), license.getSignature(), PUBLIC_KEY)) {
                    licenseResponse.setValid(true);
                    licenseResponse.setExpiryDays(license.getValidityDays());
                    licenseResponse.setPurchaseLink(license.getPurchaseLink());
                } else {
                    logger.warn("License signature verification failed for " + license.getPluginName());
                }
            } catch (Exception e) {
                e.printStackTrace();
                // Fallback: license failed, nothing to do, just return a "Not valid" response
            }
        }
        return Response.OK(licenseResponse);
        */
    }
}
