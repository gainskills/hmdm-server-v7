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

import com.hmdm.auth.IHmdmAuth;
import com.hmdm.persistence.CustomerDAO;
import com.hmdm.persistence.UnsecureDAO;
import com.hmdm.persistence.domain.Settings;
import com.hmdm.rest.json.AuthOptionsResponse;
import com.hmdm.rest.json.Response;
import com.hmdm.rest.json.UserCredentials;
import com.hmdm.persistence.domain.User;
import com.hmdm.rest.json.view.user.UserView;
import com.hmdm.service.EmailService;
import com.hmdm.service.RsaKeyService;
import com.hmdm.session.IHmdmSession;
import com.hmdm.session.IHmdmSessionProvider;
import com.hmdm.util.BackgroundTaskRunnerService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.inject.Inject;
import jakarta.inject.Named;
import jakarta.inject.Singleton;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import java.security.PublicKey;
import java.util.Base64;

/**
 * <p>A resource for authenticating the users based on provided login/password credentials.</p>
 *
 * @author isv
 */
@Singleton
@Path( "/public/auth" )
public class AuthResource {

    private static final Logger logger = LoggerFactory.getLogger(AuthResource.class);

    private UnsecureDAO userDAO;
    private CustomerDAO customerDAO;
    private UnsecureDAO settingsDAO;
    private BackgroundTaskRunnerService taskRunner;
    private boolean customerSignup;
    private EmailService emailService;
    private RsaKeyService rsaKeyService;
    private boolean transmitPassword;
    private IHmdmAuth authEngine;
    private IHmdmSessionProvider sessionProvider;

    /**
     * <p>A constructor required by Swagger.</p>
     */
    public AuthResource() {
    }

    /**
     * <p>Constructs new <code>AuthResource</code> instance. This implementation does nothing.</p>
     */
    @Inject
    public AuthResource(UnsecureDAO userDAO,
                        CustomerDAO customerDAO,
                        UnsecureDAO settingsDAO,
                        BackgroundTaskRunnerService taskRunner,
                        EmailService emailService,
                        RsaKeyService rsaKeyService,
                        @Named("customer.signup") boolean customerSignup,
                        @Named("transmit.password") boolean transmitPassword,
                        @Named("session.class") IHmdmSessionProvider sessionProvider,
                        @Named("auth.class") IHmdmAuth authEngine) {
        this.userDAO = userDAO;
        this.customerDAO = customerDAO;
        this.settingsDAO = settingsDAO;
        this.taskRunner = taskRunner;
        this.emailService = emailService;
        this.rsaKeyService = rsaKeyService;
        this.customerSignup = customerSignup;
        this.transmitPassword = transmitPassword;
        this.sessionProvider = sessionProvider;
        this.authEngine = authEngine;
    }

    /**
     * <p>Authenticates the user based on provided credentials and responds with the user account details in case of
     * successful authentication.</p>
     *
     * @param credentials the credentials to be used for authenticating the user to application.
     * @param req an incoming request.
     * @return a response containing the details for authenticated user.
     */
    @POST
    @Path( "/login" )
    @Consumes( MediaType.APPLICATION_JSON )
    @Produces( MediaType.APPLICATION_JSON )
    public Response login(UserCredentials credentials,
                          @Context HttpServletRequest req,
                          @Context HttpServletResponse resp) throws InterruptedException {
        if ( credentials.getLogin() == null || credentials.getPassword() == null ) {
            return Response.ERROR();
        }

        User user = authEngine.findUser(credentials.getLogin());
        if (user == null) {
            Thread.sleep(1000);
            return Response.ERROR();
        }
        if (user.getLastLoginFail() > System.currentTimeMillis() - 1000) {
            // No delay to avoid server overload while there's a brute force attack
            Thread.sleep(1000);
            return Response.ERROR();
        }

        String password = null;
        if (transmitPassword) {
            byte[] passEnc;
            try {
                passEnc = Base64.getDecoder().decode(credentials.getPassword());
            } catch (IllegalArgumentException e) {
                Thread.sleep(1000);
                return Response.ERROR();
            }
            password = rsaKeyService.decrypt(passEnc);
            if (password == null) {
                Thread.sleep(1000);
                return Response.ERROR();
            }
        } else {
            password = credentials.getPassword();
        }

        // Web app sends MD5 hash, we need to re-hash it to compare with the DB value
        if (!authEngine.authenticate(user, password)) {
            Thread.sleep(1000);
            return Response.ERROR();
        }

        try {
            user = userDAO.ensureAuthToken(user);
            if (user == null) {
                return Response.ERROR();
            }
            int customerId = user.getCustomerId();
            this.taskRunner.submitWrite(() -> {
                this.customerDAO.recordLastLoginTime(customerId, System.currentTimeMillis());
            });

            Settings settings = settingsDAO.getSettings(user.getCustomerId());
            boolean twoFactorNeeded = false;
            if (settings != null) {
                if (settings.isTwoFactor()) {
                    twoFactorNeeded = true;
                    user.setTwoFactor(true);
                }
                user.setIdleLogout(settings.getIdleLogout());
            }

            user.setPassword(null);
            user.setNewPassword(null);
            user.setSingleCustomer(userDAO.isSingleCustomer());

            // Prevent session fixation: drop the session sent by the client and issue a new session ID.
            // Persist user only after authToken and twoFactor flags are finalized.
            IHmdmSession oldSession = sessionProvider.getSession(req);
            if (oldSession != null) {
                oldSession.invalidate();
            }
            IHmdmSession userSession = sessionProvider.getOrCreateSession(req, resp, true);
            if (twoFactorNeeded) {
                userSession.setTwoFactorNeeded(true);
            }
            userSession.setUser(user);

            return Response.OK(new UserView(user));
        } catch (Exception e) {
            logger.error("Unexpected error when creating authenticated session", e);
            return Response.INTERNAL_ERROR();
        }
    }

    /**
     * <p>Logs the current user out by invalidating the current session.</p>
     *
     * @param req an incoming request.
     */
    @POST
    @Path( "/logout" )
    public void logout( @Context HttpServletRequest req, @Context HttpServletResponse resp ) {
        IHmdmSession session = sessionProvider.getSession(req);
        if (session != null) {
            session.invalidate();
        }
        sessionProvider.invalidateSession(req, resp);
    }


    /**
     * <p>Returns the login options</p>
     */
    @GET
    @Path( "/options" )
    public Response options() {
        AuthOptionsResponse response = new AuthOptionsResponse();
        response.setSignup(emailService.isConfigured() && customerSignup);
        response.setRecover(emailService.isConfigured());
        if (transmitPassword) {
            PublicKey publicKey = rsaKeyService.getPublicKey();
            byte[] keyBytes = publicKey.getEncoded();
            String encoded = Base64.getEncoder().encodeToString(keyBytes);
            response.setPublicKey(encoded);
        }
        return Response.OK(response);
    }
}
