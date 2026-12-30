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

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

import jakarta.inject.Named;

import com.hmdm.notification.PushService;
import com.hmdm.persistence.*;
import com.hmdm.persistence.domain.*;
import com.hmdm.rest.json.*;
import com.hmdm.security.SecurityContext;
import com.hmdm.security.SecurityException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.hmdm.util.FileExistsException;

import java.io.File;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Tag(name = "Application")
@SecurityRequirement(name = "Bearer Token")
@Singleton
@Path("/private/applications")
public class ApplicationResource {

    // A logging service
    private static final Logger logger  = LoggerFactory.getLogger(ApplicationResource.class);
    private File baseDirectory;
    private ApplicationDAO applicationDAO;
    private ConfigurationDAO configurationDAO;
    private UnsecureDAO unsecureDAO;
    private PushService pushService;

    /**
     * <p>A constructor required by Swagger.</p>
     */
    public ApplicationResource() {
    }

    @Inject
    public ApplicationResource(ApplicationDAO applicationDAO,
                               ConfigurationDAO configurationDAO,
                               UnsecureDAO unsecureDAO,
                               PushService pushService,
                               @Named("files.directory") String filesDirectory) {
        this.applicationDAO = applicationDAO;
        this.configurationDAO = configurationDAO;
        this.unsecureDAO = unsecureDAO;
        this.pushService = pushService;
        this.baseDirectory = new File(filesDirectory);

        if (!this.baseDirectory.exists()) {
            this.baseDirectory.mkdirs();
        }
    }

    // =================================================================================================================
    @Operation(
            summary = "Get all applications",
            description = "Gets the list of all available applications"
    )
    @ApiResponse(
            responseCode = "200",
            content = @Content(
                    array = @ArraySchema(schema = @Schema(implementation = Application.class))
            )
    )
    @GET
    @Path("/search")
    @Produces(MediaType.APPLICATION_JSON)
    public Response getAllApplications() {
        if (!SecurityContext.get().hasPermission("applications")) {
            logger.error("Unauthorized attempt to access application list by user " +
                    SecurityContext.get().getCurrentUserName());
            return Response.PERMISSION_DENIED();
        }
        List<Application> applications = this.applicationDAO.getAllApplications();
        this.applicationDAO.setApplicationSizes(applications);
        return Response.OK(applications);
    }

 // =================================================================================================================
    @Operation(
            summary = "Search applications",
            description = "Search applications meeting the specified filter value"
    )
    @ApiResponse(
            responseCode = "200",
            content = @Content(
                    array = @ArraySchema(schema = @Schema(implementation = Application.class))
            )
    )
    @GET
    @Path("/search/{value}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response searchApplications(@PathParam("value") @Parameter(description = "A filter value") String value) {
        if (!SecurityContext.get().hasPermission("applications")) {
            logger.error("Unauthorized attempt to access application list by user " +
                    SecurityContext.get().getCurrentUserName());
            return Response.PERMISSION_DENIED();
        }
        List<Application> applications = this.applicationDAO.getAllApplicationsByValue(value);
        this.applicationDAO.setApplicationSizes(applications);
        return Response.OK(applications);
    }

    // =================================================================================================================
    @Operation(
            summary = "Get application categories",
            description = "Gets the list of categories which can be assigned to applications"
    )
    @ApiResponse(
            responseCode = "200",
            content = @Content(
                    array = @ArraySchema(schema = @Schema(implementation = ApplicationCategory.class))
            )
    )
    @GET
    @Path("/categories")
    @Produces(MediaType.APPLICATION_JSON)
    public Response getApplicationCategories() {
        // The enrollment wizard needs the categories too, it's available with the access to configurations
        if (!SecurityContext.get().hasPermission("applications") &&
                !SecurityContext.get().hasPermission("configurations")) {
            logger.error("Unauthorized attempt to access application categories by user " +
                    SecurityContext.get().getCurrentUserName());
            return Response.PERMISSION_DENIED();
        }
        return Response.OK(this.applicationDAO.getApplicationCategories());
    }

    // =================================================================================================================

    /**
     * <p>Gets the list of application ids/names matching the specified filter for autocompletions.</p>
     *
     * @param filter a filter to be used for filtering the records.
     * @return a response with list of devices matching the specified filter.
     */
    @Operation(summary = "Get app ids and names for autocompletions")
    @POST
    @Path("/autocomplete")
    @Produces(MediaType.APPLICATION_JSON)
    public Response getApplicationsForAutocomplete(String filter) {
        try {
            List<LookupItem> applications
                    = this.applicationDAO.getApplicationPkgLookup(filter, 10);
            return Response.OK(applications);
        } catch (Exception e) {
            logger.error("Failed to search the applications due to unexpected error. Filter: {}", filter, e);
            return Response.INTERNAL_ERROR();
        }
    }

    // =================================================================================================================
    @Operation(
            summary = "Get application versions",
            description = "Gets the list of versions for specified application"
    )
    @ApiResponse(
            responseCode = "200",
            content = @Content(
                    array = @ArraySchema(schema = @Schema(implementation = ApplicationVersion.class))
            )
    )
    @GET
    @Path("/{id}/versions")
    @Produces(MediaType.APPLICATION_JSON)
    public Response getAllApplicationVersions(@PathParam("id") @Parameter(description = "Application ID") Integer id) {
        if (!SecurityContext.get().hasPermission("applications")) {
            logger.error("Unauthorized attempt to access application version list by user " +
                    SecurityContext.get().getCurrentUserName());
            return Response.PERMISSION_DENIED();
        }
        try {
            List<ApplicationVersion> versions = this.applicationDAO.getApplicationVersions(id);
            this.applicationDAO.setApplicationVersionSizes(versions);
            return Response.OK(versions);
        } catch (Exception e) {
            logger.error("Failed to retrieve the versions for application #{}", id, e);
            return Response.INTERNAL_ERROR();
        }
    }

    // =================================================================================================================
    @Operation(
            summary = "Get application",
            description = "Gets the details for specified application"
    )
    @ApiResponse(
            responseCode = "200",
            content = @Content(schema = @Schema(implementation = Application.class))
    )
    @GET
    @Path("/{id}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response getApplication(@PathParam("id")
                                   @Parameter(description = "Application ID", schema = @Schema(type = "integer"))
                                       Integer id) {
        if (!SecurityContext.get().hasPermission("applications")) {
            logger.error("Unauthorized attempt to access application list by user " +
                    SecurityContext.get().getCurrentUserName());
            return Response.PERMISSION_DENIED();
        }
        try {
            return Response.OK(this.applicationDAO.getApplicationById(id));
        } catch (SecurityException e) {
            logger.warn("Unauthorized access to application #{} by user {}", id, SecurityContext.get().getCurrentUserName());
            return Response.PERMISSION_DENIED();
        } catch (Exception e) {
            logger.error("Failed to retrieve the details for application #{}", id, e);
            return Response.INTERNAL_ERROR();
        }
    }

    // =================================================================================================================
    @Operation(
            summary = "Create or update Android application",
            description = "Create a new Android application (if id is not provided) or update existing one otherwise."
    )
    @Path("/android")
    @PUT
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response updateApplication(Application application) {
        if (!SecurityContext.get().hasPermission("edit_applications")) {
            logger.error("Unauthorized attempt to update application by user " +
                    SecurityContext.get().getCurrentUserName());
            return Response.PERMISSION_DENIED();
        }
        try {
            if (application.getId() == null) {
                final int appId = this.applicationDAO.insertApplication(application);
                application = this.applicationDAO.findById(appId);
                return Response.OK(application);
            } else {
                this.applicationDAO.updateApplication(application);
                if (application.getUrl() != null && application.getLatestVersion() != null && !application.isSplit()) {
                    ApplicationVersion version = applicationDAO.findApplicationVersionById(application.getLatestVersion());
                    if (version != null) {
                        version.setUrl(application.getUrl());
                        applicationDAO.updateApplicationVersion(version);
                        logger.info("Application " + application.getPkg() + " updated to version " + version.getVersion() +
                                ", user " + SecurityContext.get().getCurrentUserName());
                    }
                }
                return Response.OK();
            }
        } catch (DuplicateApplicationException e) {
            logger.error("Failed to create or update application", e);
            return Response.DUPLICATE_APPLICATION();
        } catch (RecentApplicationVersionExistsException e) {
            logger.error("Failed to create or update application", e);
            return Response.RECENT_APPLICATION_VERSION_EXISTS();
        } catch (CommonAppAccessException e) {
            logger.error("Failed to create or update application", e);
            return Response.COMMON_APPLICATION_ACCESS_PROHIBITED();
        } catch (FileExistsException e) {
            logger.error("Failed to create or update application", e);
            return Response.FILE_EXISTS();
        } catch (Exception e) {
            logger.error("Failed to create or update application", e);
            return Response.INTERNAL_ERROR();
        }
    }

    // =================================================================================================================
    @Operation(
            summary = "Create or update Web-page application",
            description = "Create a new Web-page application (if id is not provided) or update existing one otherwise."
    )
    @Path("/web")
    @PUT
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response updateWebApplication(Application application) {
        if (!SecurityContext.get().hasPermission("edit_applications")) {
            logger.error("Unauthorized attempt to update application by user " +
                    SecurityContext.get().getCurrentUserName());
            return Response.PERMISSION_DENIED();
        }
        try {
            if (application.getId() == null) {
                final int appId = this.applicationDAO.insertWebApplication(application);
                application = this.applicationDAO.findById(appId);
                return Response.OK(application);
            } else {
                // TODO : ISV : Handle the scenario for inserting new version for the same package here
                this.applicationDAO.updateWebApplication(application);
                if (application.getUrl() != null && application.getLatestVersion() != null) {
                    ApplicationVersion version = applicationDAO.findApplicationVersionById(application.getLatestVersion());
                    if (version != null) {
                        version.setUrl(application.getUrl());
                        applicationDAO.updateApplicationVersion(version);
                    }
                }

                return Response.OK();
            }
        } catch (DuplicateApplicationException e) {
            logger.error("Failed to create or update application", e);
            return Response.DUPLICATE_APPLICATION();
        } catch (RecentApplicationVersionExistsException e) {
            logger.error("Failed to create or update application", e);
            return Response.RECENT_APPLICATION_VERSION_EXISTS();
        } catch (CommonAppAccessException e) {
            logger.error("Failed to create or update application", e);
            return Response.COMMON_APPLICATION_ACCESS_PROHIBITED();
        } catch (FileExistsException e) {
            logger.error("Failed to create or update application", e);
            return Response.FILE_EXISTS();
        } catch (Exception e) {
            logger.error("Failed to create or update application", e);
            return Response.INTERNAL_ERROR();
        }
    }

    // =================================================================================================================
    @Operation(
            summary = "Create or update application version",
            description = "Create a new application version (if id is not provided) or update existing one otherwise."
    )
    @PUT
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @Path("/versions")
    public Response updateApplicationVersion(ApplicationVersion applicationVersion) {
        if (!SecurityContext.get().hasPermission("edit_application_versions")) {
            logger.error("Unauthorized attempt to update application version by user " +
                    SecurityContext.get().getCurrentUserName());
            return Response.PERMISSION_DENIED();
        }
        try {
            if (applicationVersion.getId() == null) {
                // Here only "url" is coming, we may need to change it to urlArmeabi or urlArm64 if arch is set
                this.applicationDAO.insertApplicationVersion(applicationVersion);
                applicationVersion = this.applicationDAO.findApplicationVersionById(applicationVersion.getId());
                return Response.OK(applicationVersion);
            } else {
                logger.info("Application " + applicationVersion.getApplicationId() + " version updated: " + applicationVersion.getVersion() +
                        ", user " + SecurityContext.get().getCurrentUserName());
                this.applicationDAO.updateApplicationVersion(applicationVersion);
                return Response.OK();
            }
        } catch (DuplicateApplicationException e) {
            logger.error("Failed to create or update application version", e);
            return Response.DUPLICATE_APPLICATION();
        } catch (RecentApplicationVersionExistsException e) {
            logger.error("Failed to create or update application version", e);
            return Response.RECENT_APPLICATION_VERSION_EXISTS();
        } catch (ApplicationVersionPackageMismatchException e) {
            logger.error("Failed to create or update application version", e);

            Map<String, String> args = new HashMap<>();
            args.put("expected", e.getExpectedPackageName());
            args.put("actual", e.getActualPackageName());

            return Response.ERROR("error.application.version.pkg.mismatch", args);
        } catch (CommonAppAccessException e) {
            logger.error("Failed to create or update application version", e);
            return Response.COMMON_APPLICATION_ACCESS_PROHIBITED();
        } catch (SecurityException e) {
            // Version or application of another customer
            logger.error("Failed to create or update application version", e);
            return Response.PERMISSION_DENIED();
        } catch (FileExistsException e) {
            logger.error("Failed to create or update application version", e);
            return Response.FILE_EXISTS();
        } catch (Exception e) {
            logger.error("Failed to create or update application version", e);
            return Response.INTERNAL_ERROR();
        }
    }

    // =================================================================================================================
    @Operation(
            summary = "Delete application",
            description = "Delete an existing application"
    )
    @DELETE
    @Path("/{id}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response removeApplication(@PathParam("id")
                                      @Parameter(description = "Application ID", schema = @Schema(type = "integer"))
                                          Integer id) {
        if (!SecurityContext.get().hasPermission("edit_applications")) {
            logger.error("Unauthorized attempt to remove application by user " +
                    SecurityContext.get().getCurrentUserName());
            return Response.PERMISSION_DENIED();
        }
        try {
            Application application = applicationDAO.findById(id);
            if (application != null) {
                logger.info("Application '{}' ({}) is removed by user {}",
                        application.getName(), application.getPkg(), SecurityContext.get().getCurrentUserName());
                this.applicationDAO.removeApplicationById(id, true);
                return Response.OK();
            } else {
                logger.error("Cannot find application by id #{}", id);
                return Response.INTERNAL_ERROR();
            }
        } catch (SecurityException e) {
            logger.error("Prohibited to delete application #{} by current user", id, e);
            return Response.PERMISSION_DENIED();
        } catch (ApplicationReferenceExistsException e) {
            logger.error("Prohibited to delete application #{} as it is still referenced in configurations", id, e);
            return Response.APPLICATION_CONFIG_REFERENCE_EXISTS();
        } catch (Exception e) {
            logger.error("Failed to delete application #{} due to unexpected error", id, e);
            return Response.INTERNAL_ERROR();
        }
    }

    // =================================================================================================================
    @Operation(
            summary = "Delete application version",
            description = "Delete an existing application version"
    )
    @DELETE
    @Path("/versions/{id}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response removeApplicationVersion(@PathParam("id")
                                             @Parameter(description = "Application Version ID", schema = @Schema(type = "integer"))
                                                 Integer id) {
        if (!SecurityContext.get().hasPermission("edit_application_versions")) {
            logger.error("Unauthorized attempt to delete application version by user " +
                    SecurityContext.get().getCurrentUserName());
            return Response.PERMISSION_DENIED();
        }
        try {
            ApplicationVersion version = applicationDAO.findApplicationVersionById(id);
            if (version != null) {
                Application application = applicationDAO.findById(version.getApplicationId());
                if (application != null) {
                    logger.info("Version {} of application '{}' ({}) is removed by user {}",
                            version.getVersion(), application.getName(), application.getPkg(),
                            SecurityContext.get().getCurrentUserName());
                } else {
                    logger.info("Version {} of unexisting application {} is removed by user {}",
                            version.getVersion(), version.getApplicationId(), SecurityContext.get().getCurrentUserName());
                }
                this.applicationDAO.removeApplicationVersionByIdWithAPKFile(id);
                return Response.OK();
            } else {
                logger.error("Cannot find application version by id #{}", id);
                return Response.INTERNAL_ERROR();
            }
        } catch (SecurityException e) {
            logger.error("Prohibited to delete application version #{} by current user", id, e);
            return Response.PERMISSION_DENIED();
        } catch (ApplicationReferenceExistsException e) {
            logger.error("Prohibited to delete application version #{} as it is still referenced in configurations", id, e);
            return Response.APPLICATION_CONFIG_REFERENCE_EXISTS();
        } catch (Exception e) {
            logger.error("Failed to delete application version #{} due to unexpected error", id, e);
            return Response.INTERNAL_ERROR();
        }
    }

    // =================================================================================================================
    @Operation(
            summary = "Get application configurations",
            description = "Gets the list of configurations using requested application"
    )
    @ApiResponse(
            responseCode = "200",
            content = @Content(
                    array = @ArraySchema(schema = @Schema(implementation = ApplicationConfigurationLink.class))
            )
    )
    @GET
    @Path("/configurations/{id}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response getApplicationConfigurations(@PathParam("id")
                                                 @Parameter(description = "Application ID", schema = @Schema(type = "integer"))
                                                     Integer id) {
        if (!SecurityContext.get().hasPermission("applications")) {
            logger.error("Unauthorized attempt to get application configurations by user " +
                    SecurityContext.get().getCurrentUserName());
            return Response.PERMISSION_DENIED();
        }
        return Response.OK(this.applicationDAO.getApplicationConfigurations(id));
    }

    // =================================================================================================================
    @Operation(
            summary = "Get application version configurations",
            description = "Gets the list of configurations using requested application version"
    )
    @ApiResponse(
            responseCode = "200",
            content = @Content(
                    array = @ArraySchema(schema = @Schema(implementation = ApplicationConfigurationLink.class))
            )
    )
    @GET
    @Path("/version/{id}/configurations")
    @Produces(MediaType.APPLICATION_JSON)
    public Response getApplicationVersionConfigurations(
            @PathParam("id")
            @Parameter(description = "Application Version ID", schema = @Schema(type = "integer"))
            Integer id
    ) {
        if (!SecurityContext.get().hasPermission("applications")) {
            logger.error("Unauthorized attempt to get application version configurations by user " +
                    SecurityContext.get().getCurrentUserName());
            return Response.PERMISSION_DENIED();
        }
        try {
            return Response.OK(this.applicationDAO.getApplicationVersionConfigurations(id));
        } catch (Exception e) {
            logger.error("Failed to get list of application version configurations", e);
            return Response.INTERNAL_ERROR();
        }
    }

    // =================================================================================================================
    @Operation(
            summary = "Update application configurations",
            description = "Updates the list of configurations using requested application"
    )
    @POST
    @Path("/configurations")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response updateApplicationConfigurations(LinkConfigurationsToAppRequest request) {
        if (!SecurityContext.get().hasPermission("edit_applications")) {
            logger.error("Unauthorized attempt to update application configurations by user " +
                    SecurityContext.get().getCurrentUserName());
            return Response.PERMISSION_DENIED();
        }
        try {
            User user = SecurityContext.get().getCurrentUser().get();
            if (request != null && request.getConfigurations() != null && !user.isAllConfigAvailable()) {
                // Keep only configurations accessible to the current user (DAO enforces tenant/config ownership in SQL)
                request.getConfigurations().removeIf(c -> c == null ||
                        user.getConfigurations() == null ||
                        user.getConfigurations().stream().noneMatch(uc -> uc.getId() == c.getConfigurationId()));
            }
            logger.info("Application configurations updated by user " + SecurityContext.get().getCurrentUserName());
            this.applicationDAO.updateApplicationConfigurations(request);

            if (request != null && request.getConfigurations() != null) {
                for (ApplicationConfigurationLink configurationLink : request.getConfigurations()) {
                    if (configurationLink != null && configurationLink.isNotify()) {
                        this.pushService.notifyDevicesOnUpdate(configurationLink.getConfigurationId());
                    }
                }
            }

            return Response.OK();
        } catch (com.hmdm.security.SecurityException e) {
            logger.warn("Unauthorized attempt to update application configurations: {}", e.getMessage());
            return Response.PERMISSION_DENIED();
        } catch (Exception e) {
            logger.error("Unexpected error when updating application configurations", e);
            return Response.INTERNAL_ERROR();
        }
    }

    // =================================================================================================================
    @Operation(
            summary = "Update application version configurations",
            description = "Updates the list of configurations using requested application version"
    )
    @POST
    @Path("/version/configurations")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response updateApplicationVersionConfigurations(LinkConfigurationsToAppVersionRequest request) {
        if (!SecurityContext.get().hasPermission("edit_application_versions")) {
            logger.error("Unauthorized attempt to update application version configurations by user " +
                    SecurityContext.get().getCurrentUserName());
            return Response.PERMISSION_DENIED();
        }
        try {
            User user = SecurityContext.get().getCurrentUser().get();
            if (!user.isAllConfigAvailable()) {
                // Remove all configurations unavailable to user (noneMatch: findFirst() is never null, nothing was removed)
                request.getConfigurations().removeIf(c ->
                        user.getConfigurations().stream().noneMatch(uc -> uc.getId() == c.getConfigurationId()));
            }
            logger.info("Application version configurations updated by user " +
                    SecurityContext.get().getCurrentUserName());
            java.util.Set<Integer> affected = this.applicationDAO.updateApplicationVersionConfigurationsAndReturnAffected(request, user);
            java.util.Set<Integer> submittedIds = new java.util.HashSet<>();
            java.util.Set<Integer> notifyIds = new java.util.LinkedHashSet<>();
            for (ApplicationVersionConfigurationLink configurationLink : request.getConfigurations()) {
                submittedIds.add(configurationLink.getConfigurationId());
                if (configurationLink.isNotify()) {
                    notifyIds.add(configurationLink.getConfigurationId());
                }
            }
            for (Integer affectedId : affected) {
                if (!submittedIds.contains(affectedId)) {
                    notifyIds.add(affectedId);
                }
            }
            for (Integer configId : notifyIds) {
                this.pushService.notifyDevicesOnUpdate(configId);
            }

            return Response.OK();
        } catch (SecurityException e) {
            // Version or configuration of another customer, or a configuration not available to the user
            logger.error("Rejected update of application version configurations", e);
            return Response.PERMISSION_DENIED();
        } catch (Exception e) {
            logger.error("Unexpected error when updating application configurations", e);
            return Response.INTERNAL_ERROR();
        }
    }

    @Operation(summary = "", hidden = true)
    @GET
    @Path("/admin/search")
    @Produces(MediaType.APPLICATION_JSON)
    public Response getAllAdminApplications() {
        return Response.OK(this.applicationDAO.getAllAdminApplications());
    }

    @Operation(summary = "", hidden = true)
    @GET
    @Path("/admin/search/{value}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response searchAdminApplications(@PathParam("value") String value) {
        return Response.OK(this.applicationDAO.getAllAdminApplicationsByValue(value));
    }

    @Operation(summary = "", hidden = true)
    @GET
    @Path("/admin/common/{id}")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response turnApplicationIntoCommon(@PathParam("id") Integer id) {
        try {
            logger.info("Turn application into common: " + id);
            this.applicationDAO.turnApplicationIntoCommon(id);
            return Response.OK();
        } catch (DuplicateApplicationException e) {
            logger.error("Failed to turn application with ID: {} into common", id, e);
            return Response.DUPLICATE_APPLICATION();
        } catch (Exception e) {
            logger.error("Failed to turn application with ID: {} into common", id, e);
            return Response.INTERNAL_ERROR();
        }
    }

    // =================================================================================================================
    @Operation(
            summary = "Validate application package",
            description = "Validate the application package ID for uniqueness"
    )
    @ApiResponse(
            responseCode = "200",
            content = @Content(
                    array = @ArraySchema(schema = @Schema(implementation = Application.class))
            )
    )
    @Path("/validatePkg")
    @PUT
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response validateApplication(Application application) {
        try {
            final List<Application> sameNameApps = this.applicationDAO.getApplicationsForName(application);
            for (Application app : sameNameApps) {
                if (!app.getPkg().equalsIgnoreCase(application.getPkg())) {
                    return Response.ERROR("error.app.name.exists");
                }
            }
            final List<Application> otherApps = this.applicationDAO.getApplicationsForPackageID(application);
            return Response.OK(otherApps);
        } catch (Exception e) {
            logger.error("Failed to validate application", e);
            return Response.INTERNAL_ERROR();
        }
    }
}
