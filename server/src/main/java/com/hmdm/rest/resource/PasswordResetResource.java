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

import com.hmdm.persistence.CommonDAO;
import com.hmdm.persistence.UnsecureDAO;
import com.hmdm.persistence.UserDAO;
import com.hmdm.persistence.domain.Customer;
import com.hmdm.persistence.domain.Settings;
import com.hmdm.persistence.domain.User;
import com.hmdm.rest.json.Response;
import com.hmdm.security.SecurityContext;
import com.hmdm.service.EmailService;
import com.hmdm.session.IHmdmSession;
import com.hmdm.session.IHmdmSessionProvider;
import com.hmdm.util.PasswordUtil;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.inject.Inject;
import jakarta.inject.Named;
import jakarta.inject.Singleton;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import java.util.Optional;

@Tag(name = "Password-Reset")
@Singleton
@Path("/public/passwordReset")
public class PasswordResetResource {

    private static final Logger logger = LoggerFactory.getLogger(PasswordResetResource.class);

    private String baseUrl;
    private CommonDAO commonDAO;
    private UnsecureDAO unsecureDAO;
    private EmailService emailService;
    private IHmdmSessionProvider sessionProvider;

    // A password recovery link sent by email is valid for 24 hours
    private static final long RECOVERY_TOKEN_TTL_MS = 24 * 3600 * 1000L;

    /**
     * <p>A constructor required by Swagger.</p>
     */
    public PasswordResetResource() {
    }

    /**
     * <p>Constructs new <code>PasswordResetResource</code> instance. This implementation does nothing.</p>
     */
    @Inject
    public PasswordResetResource(CommonDAO commonDAO, UnsecureDAO unsecureDAO, EmailService emailService,
                                 @Named("base.url") String baseUrl,
                                 @Named("session.class") IHmdmSessionProvider sessionProvider) {
        this.commonDAO = commonDAO;
        this.unsecureDAO = unsecureDAO;
        this.emailService = emailService;
        this.baseUrl = baseUrl;
        this.sessionProvider = sessionProvider;
    }

    // =================================================================================================================
    @Operation(
            summary = "Get settings by token",
            description = "Returns the user settings by password reset token."
    )
    @ApiResponse(
            responseCode = "200",
            content = @Content(schema = @Schema(implementation = User.class))
    )
    @GET
    @Path("/settings/{token}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response getSettings(@PathParam("token") @Parameter(description = "Password reset token") String token) {
        try {
            User user = unsecureDAO.findByPasswordResetToken(token);
            if (user == null || isRecoveryTokenExpired(user)) {
                return Response.ERROR("error.user.not.found");
            }

            return SecurityContext.callAs(user, () -> {
                Settings settings = Optional.ofNullable(this.commonDAO.getSettings()).orElse(new Settings());
                settings.setSingleCustomer(unsecureDAO.isSingleCustomer());
                if (!settings.isSingleCustomer()) {
                    this.commonDAO.loadCustomerSettings(settings);
                }
                return Response.OK(settings);
            });
        } catch (Exception e) {
            logger.error("Unexpected error when getting the settings for customer", e);
            return Response.INTERNAL_ERROR();
        }
    }

    // =================================================================================================================
    @Operation(
            summary = "Reset password",
            description = "Resets the user password"
    )
    @POST
    @Path("/reset")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response updatePassword(User newData, @Context HttpServletRequest req) {
        try {
            if (newData == null || newData.getNewPassword() == null || newData.getNewPassword().trim().isEmpty()) {
                return Response.ERROR("error.password.empty");
            }
            User user = unsecureDAO.findByPasswordResetToken(newData.getPasswordResetToken());
            if (user == null || isRecoveryTokenExpired(user)) {
                return Response.ERROR("error.user.not.found");
            }

            user.setNewPassword(PasswordUtil.getHashFromMd5(newData.getNewPassword()));
            // New auth token: sessions and JWTs issued with the old password become invalid
            user.setAuthToken(PasswordUtil.generateToken());
            user.setPasswordReset(false);
            user.setPasswordResetToken(null);
            unsecureDAO.setUserNewPasswordUnsecure(user);
            updateSessionAuthToken(req, user);
            user.setPassword(null);
            user.setNewPassword(null);
            return Response.OK(user);
        } catch (Exception e) {
            logger.error("Unexpected error when resetting the user password", e);
            return Response.INTERNAL_ERROR();
        } finally {
            SecurityContext.release();
        }
    }

    // =================================================================================================================
    @Operation(
            summary = "Password recovery feature",
            description = "Checks if the password can be recovered."
    )
    @GET
    @Deprecated
    @Path("/canRecover")
    @Produces(MediaType.APPLICATION_JSON)
    public Response canRecover() {
        if (emailService.isConfigured()) {
            return Response.OK();
        } else {
            return Response.ERROR();
        }
    }

    // =================================================================================================================
    @Operation(
            summary = "Request password recovery",
            description = "Checks if the password can be recovered."
    )
    @GET
    @Path("/recover/{username}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response recover(@PathParam("username")
                            @Parameter(description = "Login of the user who wants to recover the password")
                                String username) {
        try {
            User user = unsecureDAO.findByLoginOrEmail(username);
            if (user == null) {
                logger.warn("Can't recover password for user " + username + ": user not found");
                //return Response.ERROR("error.user.not.found");
                // Fix the user discovery vulnerability
                return Response.OK();
            }
            if (!emailService.isConfigured()) {
                logger.warn("Can't recover password for user " + username + ": email sender not configured");
                //return Response.ERROR("error.email.not.configured");
                // Fix the user discovery vulnerability
                return Response.OK();
            }
            if (user.getEmail() == null || user.getEmail().trim().equals("")) {
                logger.warn("Can't recover password for user " + username + ": no email for user");
                // return Response.ERROR("error.email.not.found");
                // Fix the user discovery vulnerability
                return Response.OK();
            }

            // A new token for every request (not reused), its time of issue starts the expiry period
            unsecureDAO.setPasswordRecoveryTokenUnsecure(user, PasswordUtil.generateToken(), System.currentTimeMillis());

            Customer customer = unsecureDAO.getCustomerByIdUnsecure(user.getCustomerId());
            String language = customer == null ? "" : customer.getLanguage();
            if (emailService.sendEmail(user.getEmail(), emailService.getRecoveryEmailSubj(language),
                    emailService.getRecoveryEmailBody(language, user.getPasswordResetToken()))) {
                return Response.OK();
            } else {
                // Error is logged by the emailService.sendEmail method
                // return Response.INTERNAL_ERROR();
                // Fix the user discovery vulnerability
                return Response.OK();
            }

        } catch (Exception e) {
            logger.error("Unexpected error when requesting the password recovery for user " + username, e);
            return Response.INTERNAL_ERROR();
        }
    }

    /**
     * <p>Keeps the session of the user who has just changed the password valid (#30813): a forced password change
     * follows the login, and the web panel goes on with the session issued by that login. Other sessions keep the old
     * auth token and are refused.</p>
     */
    private void updateSessionAuthToken(HttpServletRequest req, User user) {
        IHmdmSession session = sessionProvider.getSession(req);
        User sessionUser = session == null ? null : session.getUser();
        // No session if the password is recovered by email; the browser may also have a session of another user
        if (sessionUser == null || !user.getId().equals(sessionUser.getId())) {
            return;
        }
        sessionUser.setAuthToken(user.getAuthToken());
        sessionUser.setPasswordReset(false);
        session.setUser(sessionUser);
    }

    /**
     * <p>A token sent by email for password recovery expires; a token of a reset required by the admin (passwordReset
     * flag, given to the user after login with the old password) doesn't.</p>
     */
    private static boolean isRecoveryTokenExpired(User user) {
        if (user.isPasswordReset()) {
            return false;
        }
        return user.getPasswordResetTime() == null ||
                user.getPasswordResetTime() + RECOVERY_TOKEN_TTL_MS < System.currentTimeMillis();
    }
}
