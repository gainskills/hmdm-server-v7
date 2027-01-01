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

import com.hmdm.session.IHmdmSession;
import com.hmdm.session.IHmdmSessionProvider;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import jakarta.inject.Singleton;

import com.hmdm.persistence.CommonDAO;
import com.hmdm.persistence.UnsecureDAO;
import com.hmdm.persistence.domain.Settings;
import com.hmdm.util.PasswordUtil;
import com.hmdm.persistence.UserDAO;
import com.hmdm.persistence.domain.User;
import com.hmdm.persistence.domain.UserRole;
import com.hmdm.rest.json.Response;
import com.hmdm.security.SecurityContext;
import com.hmdm.security.SecurityException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

@Tag(name = "User")
@SecurityRequirement(name = "Bearer Token")
@Singleton
@Path("/private/users")
public class UserResource {

    private static final Logger logger = LoggerFactory.getLogger(UserResource.class);
    private static final String sessionCredentials = "credentials";

    private UserDAO userDAO;
    private CommonDAO settingsDAO;
    private UnsecureDAO unsecureDAO;
    private IHmdmSessionProvider sessionProvider;

    /**
     * <p>A constructor required by Swagger.</p>
     */
    public UserResource() {
    }

    /**
     * <p>Constructs new <code>UserResource</code> instance. This implementation does nothing.</p>
     */
    @Inject
    public UserResource(UserDAO userDAO,
                        CommonDAO settingsDAO,
                        UnsecureDAO unsecureDAO,
                        @Named("session.class") IHmdmSessionProvider sessionProvider) {
        this.userDAO = userDAO;
        this.settingsDAO = settingsDAO;
        this.unsecureDAO = unsecureDAO;
        this.sessionProvider = sessionProvider;
    }

    // =================================================================================================================
    @Operation(
            summary = "Get user details",
            description = "Returns the details for the user account referenced by the specified ID."
    )
    @ApiResponse(
            responseCode = "200",
            content = @Content(schema = @Schema(implementation = User.class))
    )
    @GET
    @Path("/{id}")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)

    public Response getUserDetails(@PathParam("id")
                                   @Parameter(description = "User ID", schema = @Schema(type = "integer"))
                                       int id) {
        return SecurityContext.get().getCurrentUser().map(u -> {
            if (u.getId() != id && !SecurityContext.get().hasPermission("settings")) {
            logger.error("Unauthorized attempt to access user details by user " +
                u.getLogin());
                return Response.PERMISSION_DENIED();
            }
            try {
                User userDetails = u.isSuperAdmin() ? unsecureDAO.findById(id) : userDAO.getUserDetails(id);
                if (userDetails == null) {
                    return Response.ERROR("error.user.not.found");
                }
                userDetails.setPassword(null);
                return Response.OK(userDetails);
            } catch (SecurityException e) {
                logger.warn("Unauthorized attempt to access user {}: {}", id, e.getMessage());
                return Response.PERMISSION_DENIED();
            }
        })
        .orElse(Response.PERMISSION_DENIED());
    }

    // =================================================================================================================
    @Operation(
            summary = "Get current user details",
            description = "Returns the details for the current user account"
    )
    @ApiResponse(
            responseCode = "200",
            content = @Content(schema = @Schema(implementation = User.class))
    )
    @GET
    @Path("/current")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response getCurrentUserDetails() {
        return SecurityContext.get().getCurrentUser().map(u -> {
            User userDetails = userDAO.getUserDetails(u.getId());
            userDetails.setPassword(null);
            userDetails.setSingleCustomer(unsecureDAO.isSingleCustomer());

            return Response.OK(userDetails);
        }).orElse(Response.OK(null));
    }

    // =================================================================================================================

    @Operation(
            summary = "List all users",
            description = "Gets the list of all existing user accounts"
    )
    @ApiResponse(
            responseCode = "200",
            content = @Content(
                    array = @ArraySchema(schema = @Schema(implementation = User.class))
            )
    )
    @GET
    @Path("/all")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response getUsers(@QueryParam("filter") String filter) {
        return SecurityContext.get().getCurrentUser()
                .map(currentUser -> {
                    if (!SecurityContext.get().hasPermission("settings")) {
                        logger.error("Unauthorized attempt to access user list by user " +
                                currentUser.getLogin());
                        return Response.PERMISSION_DENIED();
                    }
                    List<User> userDetails;
                    if (filter == null || filter.isEmpty()) {
                        userDetails = userDAO.findAllUsers();
                    } else {
                        userDetails = userDAO.findAllUsers("%" + filter + "%");
                    }
                    userDetails.forEach(u -> {
                        u.setPassword(null);
                        u.setAuthToken(null);
                        u.setEditable(!u.getId().equals(currentUser.getId()));
                    });
                    return Response.OK(userDetails);
                })
                .orElse(Response.PERMISSION_DENIED());
    }

    // =================================================================================================================
    @Operation(
            summary = "Update password",
            description = "Updates the password for current user"
    )
    @ApiResponse(
            responseCode = "200",
            content = @Content(schema = @Schema(implementation = User.class))
    )
    @PUT
    @Path("/current")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response updatePassword(User user) {
        return SecurityContext.get().getCurrentUser().map(u -> {
            if (!u.getId().equals(user.getId())) {
                logger.warn("Failed to update password: u.getId()=" + u.getId() + ", user.getId()=" + user.getId());
                return Response.PERMISSION_DENIED();
            }

            // The account is taken from the session: the login in the request may name another user (#30626).
            // The ID is verified because the login could be changed after the session was created
            User dbUser = userDAO.findByLoginOrEmail(u.getLogin());
            if (dbUser == null || !dbUser.getId().equals(u.getId())) {
                logger.warn("Failed to update password: account {} not found by login {}", u.getId(), u.getLogin());
                return Response.PERMISSION_DENIED();
            }
            return updatePassword(dbUser, user);

        }).orElse(Response.PERMISSION_DENIED());
    }

    // =================================================================================================================
    @Operation(
            summary = "Create or update user",
            description = "Creates a new user account (if id is not provided) or update existing one otherwise."
    )
    @PUT
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response updateUser(User user) {
        return SecurityContext.get().getCurrentUser().map(u -> {
            if (!u.getUserRole().isSuperAdmin() && !this.userDAO.isOrgAdmin(u)) {
                logger.warn("Failed to update user {}: must be org admin or superadmin", user.getLogin());
                return Response.PERMISSION_DENIED();
            }
            // The role comes from the client, so non-super-admins can't grant the super-admin role
            // or modify a super-admin account
            if (!this.userDAO.isRoleAssignmentAllowed(user)) {
                logger.warn("Failed to update user {}: role assignment not allowed for user {}", user.getLogin(), u.getLogin());
                return Response.PERMISSION_DENIED();
            }
            try {
                String userEmail = user.getEmail();
                if (userEmail != null && !userEmail.equals("")) {
                    User dbUser = unsecureDAO.findByEmail(userEmail);
                    if (dbUser != null && !dbUser.getId().equals(user.getId())) {
                        logger.warn("User with email {} already exists, id {}", userEmail, dbUser.getId());
                        return Response.ERROR("error.duplicate.email");
                    }
                }
                Settings settings = Optional.ofNullable(settingsDAO.getSettings()).orElse(new Settings());
                if (user.getId() == null) {
                    User dbUser = unsecureDAO.findByLogin(user.getLogin());
                    if (dbUser != null) {
                        logger.error("Failed to create user {}: duplicate login", user.getLogin());
                        return Response.ERROR("error.duplicate.login");
                    }
                    // Password is required for new users only
                    if (user.getNewPassword() == null) {
                        logger.warn("Failed to create user {}: empty password", user.getLogin());
                        return Response.ERROR("error.password.empty");
                    }
                    user.setCustomerId(SecurityContext.get().getCurrentUser().get().getCustomerId());
                    updatePasswordWithReset(user, user.getNewPassword(), settings.isPasswordReset());
                    this.userDAO.insert(user);
                } else {
                    User dbUser = unsecureDAO.findByLogin(user.getLogin());
                    if (dbUser != null && !user.getId().equals(dbUser.getId())) {
                        logger.error("Failed to create user {}: duplicate login", user.getLogin());
                        return Response.ERROR("error.duplicate.login");
                    }
                    // Preserve server-managed 2FA state: twoFactorSecret is WRITE_ONLY and omitted from GET responses,
                    // so editing a user without changing password must not wipe or overwrite it.
                    User existingUser = u.isSuperAdmin()
                            ? this.unsecureDAO.findById(user.getId())
                            : this.userDAO.getUserDetails(user.getId());
                    if (existingUser != null) {
                        user.setTwoFactorSecret(existingUser.getTwoFactorSecret());
                        user.setTwoFactorAccepted(existingUser.isTwoFactorAccepted());
                    }
                    this.userDAO.updateUserMainDetails(user);
                    // Update password only if it's specified
                    if (user.getNewPassword() != null && !user.getNewPassword().isEmpty()) {
                        updatePasswordWithReset(user, user.getNewPassword(), settings.isPasswordReset());
                        this.userDAO.updatePassword(user);
                    }
                }

                return Response.OK();
            } catch (SecurityException e) {
                logger.warn("Unauthorized attempt to save user {}: {}", user.getLogin(), e.getMessage());
                return Response.PERMISSION_DENIED();
            } catch (Exception e) {
                logger.error("Failed to create user {}: ", user.getLogin(), e);
                return Response.ERROR("error.duplicate.login");
            }
        }).orElse(Response.PERMISSION_DENIED());
    }

    private User updatePasswordWithReset(User user, String password, boolean reset) {
        user.setPasswordResetTime(null);
        user.setTwoFactorSecret(null);
        user.setTwoFactorAccepted(false);
        user.setPassword(PasswordUtil.getHashFromMd5(password));
        user.setAuthToken(PasswordUtil.generateToken());
        if (reset) {
            user.setPasswordReset(true);
            user.setPasswordResetToken(PasswordUtil.generateToken());
        } else {
            user.setPasswordReset(false);
            user.setPasswordResetToken(null);
        }
        return user;
    }

    // =================================================================================================================
    @Operation(
            summary = "Delete user",
            description = "Deletes a user account referenced by the specified ID"
    )
    @DELETE
    @Path("/other/{id}")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response deleteUser(@PathParam("id")
                               @Parameter(description = "User ID", schema = @Schema(type = "integer"))
                                   int id) {
        return SecurityContext.get().getCurrentUser().map(u -> {
            if (!u.getUserRole().isSuperAdmin() && !this.userDAO.isOrgAdmin(u)) {
                logger.warn("Failed to delete user {}: must be org admin or superadmin", id);
                return Response.PERMISSION_DENIED();
            }
            try {
                userDAO.deleteUser(id);
                return Response.OK();
            } catch (SecurityException e) {
                logger.warn("Unauthorized attempt to delete user {}: {}", id, e.getMessage());
                return Response.PERMISSION_DENIED();
            } catch (Exception e) {
                logger.warn("Failed to delete user", e);
                return Response.ERROR("error.internal.server");
            }
        }).orElse(Response.PERMISSION_DENIED());
    }


    // =================================================================================================================
    @Operation(
            summary = "Update user's details",
            description = "Update user's name and email."
    )
    @PUT
    @Path("/details")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response updateUserDetails(User user) {
        return SecurityContext.get().getCurrentUser().map(u -> {
            if (user.getId() == null) {
                return Response.ERROR("error.user.not.found");
            }
            // Users may update their own details; other users' details only an admin may update
            boolean self = user.getId().equals(u.getId());
            if (!self && !u.isSuperAdmin() && !this.userDAO.isOrgAdmin(u)) {
                logger.warn("Failed to update details of user {}: not allowed for user {}", user.getId(), u.getLogin());
                return Response.PERMISSION_DENIED();
            }
            User dbUser;
            try {
                dbUser = u.isSuperAdmin() ? unsecureDAO.findById(user.getId()) : userDAO.getUserDetails(user.getId());
            } catch (SecurityException e) {
                logger.warn("Unauthorized attempt to update details of user {}: {}", user.getId(), e.getMessage());
                return Response.PERMISSION_DENIED();
            }
            if (dbUser == null) {
                return Response.ERROR("error.user.not.found");
            }
            // The stored account is checked, so an org-admin can't change a super-admin's email
            if (!self && !this.userDAO.isRoleAssignmentAllowed(dbUser)) {
                logger.warn("Failed to update details of user {}: not allowed for user {}", user.getId(), u.getLogin());
                return Response.PERMISSION_DENIED();
            }
            if (user.getEmail() == null || user.getEmail().trim().equals("")) {
                dbUser.setEmail("");
            } else if (!user.getEmail().equalsIgnoreCase(dbUser.getEmail())) {
                // Email must be unique
                User user2 = unsecureDAO.findByEmail(user.getEmail());
                if (user2 != null) {
                    logger.warn("User with email {} already exists, id {}", user.getEmail(), user2.getId());
                    return Response.ERROR("error.duplicate.email");
                }
                dbUser.setEmail(user.getEmail());
            }
            dbUser.setName(user.getName());
            try {
                userDAO.updateContactDetails(dbUser);
                // Secrets of the account must not be returned to the client
                dbUser.setPassword(null);
                dbUser.setAuthToken(null);
                dbUser.setPasswordResetToken(null);
                dbUser.setTwoFactorSecret(null);
                return Response.OK("success.operation.completed", dbUser);
            } catch (SecurityException e) {
                return Response.PERMISSION_DENIED();
            } catch (Exception e) {
                logger.error("Unexpected error when updating contact details", e);
                return Response.INTERNAL_ERROR();
            }
        }).orElse(Response.PERMISSION_DENIED());
    }

    // =================================================================================================================
    @Operation(
            summary = "List user roles",
            description = "Gets the list of all available user roles"
    )
    @ApiResponse(
            responseCode = "200",
            content = @Content(
                    array = @ArraySchema(schema = @Schema(implementation = UserRole.class))
            )
    )
    @GET
    @Path("/roles")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response listUserRoles() {
        try {
            List<UserRole> roles = userDAO.findAllUserRoles();
            return Response.OK(roles);
        } catch (Exception e) {
            e.printStackTrace();
            return Response.ERROR(e.getMessage());
        }
    }

    @Operation(summary = "", hidden = true)
    @GET
    @Path("/superadmin/all/{customerId}")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response getCustomerUsersBySuperAdmin(@PathParam("customerId") Integer customerId) {
        if (SecurityContext.get().isSuperAdmin()) {
            return Response.OK(userDAO.findAllCustomerUsers(customerId)
                    .stream()
                    .peek(user -> user.setPassword(null))
                    .collect(Collectors.toList()));
        } else {
            return Response.PERMISSION_DENIED();
        }
    }

    @Operation(summary = "", hidden = true)
    @PUT
    @Path("/superadmin/password")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response updatePasswordBySuperAdmin(User user) {
        if (SecurityContext.get().isSuperAdmin()) {
            user.setNewPassword(PasswordUtil.getHashFromMd5(user.getNewPassword()));
            userDAO.updatePasswordBySuperAdmin(user);
            return Response.OK("success.operation.completed");
        } else {
            logger.warn("Failed to update password for user {}, must be super admin", user.getLogin());
            return Response.PERMISSION_DENIED();
        }
    }

    @GET
    @Path("/impersonate/{id}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response login(@PathParam("id") Integer id,
                                        @Context HttpServletRequest req,
                                        @Context HttpServletResponse resp) throws IOException {

        return SecurityContext.get().getCurrentUser().map(u -> {
            if (!u.getUserRole().isSuperAdmin() && !this.userDAO.isOrgAdmin(u)) {
                logger.warn("Failed to impersonate as user {}: must be admin", id);
                return Response.PERMISSION_DENIED();
            }

            User user;
            try {
                user = u.getUserRole().isSuperAdmin()
                        ? this.unsecureDAO.findById(id)
                        : this.userDAO.getUserDetails(id);
            } catch (SecurityException e) {
                logger.warn("Unauthorized attempt to impersonate user {}: {}", id, e.getMessage());
                return Response.PERMISSION_DENIED();
            }
            if (user == null) {
                logger.warn("Failed to impersonate as user {}: user not found", id);
                return Response.INTERNAL_ERROR();
            }
            if (u.getCustomerId() != user.getCustomerId() && !u.getUserRole().isSuperAdmin()) {
                logger.warn("Failed to impersonate as user {}: belongs to another customer {}", id, u.getCustomerId());
                return Response.PERMISSION_DENIED();
            }
            // Only a super-admin may impersonate a super-admin (an org-admin of the master customer must not)
            if (user.getUserRole().isSuperAdmin() && !u.getUserRole().isSuperAdmin()) {
                logger.warn("Failed to impersonate as user {}: super-admin can be impersonated by super-admin only", id);
                return Response.PERMISSION_DENIED();
            }

            User full = this.unsecureDAO.findFullById(id);
            if (full == null || full.getCustomerId() != user.getCustomerId()) {
                return Response.ERROR();
            }
            user = this.unsecureDAO.ensureAuthToken(full);
            if (user == null) {
                return Response.ERROR();
            }
            if (user.getUserRole().isSuperAdmin() && !u.getUserRole().isSuperAdmin()) {
                return Response.PERMISSION_DENIED();
            }

            IHmdmSession session = sessionProvider.getSession(req);
            if (session != null) {
                session.invalidate();
            }

            user.setPassword(null);

            IHmdmSession userSession = sessionProvider.getOrCreateSession(req, resp, true);
            userSession.setUser(user);

            return Response.OK( user );

        }).orElse(Response.PERMISSION_DENIED());
    }

    private Response updatePassword(User dbUser, User user) {
        if (user.getNewPassword() == null || user.getOldPassword() == null) {
            logger.warn("Failed to update password for {}: password not specified", dbUser.getLogin());
            return Response.ERROR("error.password.wrong");
        }

        // Same brute force protection as on login: after a failure, attempts are refused for a second
        if (dbUser.getLastLoginFail() > System.currentTimeMillis() - 1000) {
            logger.warn("Failed to update password for {}: too many attempts", dbUser.getLogin());
            delayFailure();
            return Response.ERROR("error.password.wrong");
        }
        if (!PasswordUtil.passwordMatch(user.getOldPassword(), dbUser.getPassword())) {
            logger.warn("Failed to update password for {}: current password not match", dbUser.getLogin());
            unsecureDAO.setUserLoginFailTime(dbUser, System.currentTimeMillis());
            delayFailure();
            return Response.ERROR("error.password.wrong");
        }

        if (user.getNewPassword() == null || user.getNewPassword().isEmpty()) {
            logger.warn("Failed to update password for {}: new password is empty", dbUser.getLogin());
            return Response.ERROR("error.password.empty");
        }

        if (!userDAO.changeOwnPassword(dbUser, PasswordUtil.getHashFromMd5(user.getNewPassword()),
                PasswordUtil.generateToken())) {
            return Response.ERROR("error.password.wrong");
        }

        logger.info("Password for {} is updated", dbUser.getLogin());
        return Response.OK("success.operation.completed", dbUser);
    }

    // Slows down password guessing
    private void delayFailure() {
        try {
            Thread.sleep(1000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }


}
