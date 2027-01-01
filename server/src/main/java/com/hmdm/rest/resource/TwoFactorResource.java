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

import com.hmdm.persistence.UnsecureDAO;
import com.hmdm.persistence.domain.User;
import com.hmdm.rest.filter.BaseIPFilter;
import com.hmdm.rest.json.Response;
import com.hmdm.security.SecurityContext;
import com.hmdm.service.TwoFactorService;
import com.hmdm.session.IHmdmSession;
import com.hmdm.session.IHmdmSessionProvider;
import com.hmdm.session.NativeSession;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import jakarta.inject.Singleton;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.HashMap;
import java.util.Objects;
import java.time.Clock;
import java.util.concurrent.locks.Lock;
import com.google.common.util.concurrent.Striped;

/**
 * Built-in TOTP Two-Factor Authentication endpoints matching the core AuthFilter and web console contract.
 */
@Tag(name = "Two-Factor Authentication")
@Singleton
@Path("/private/plugin-twofactor")
public class TwoFactorResource {

    private static final Logger log = LoggerFactory.getLogger(TwoFactorResource.class);
    private static final Logger auditLogger = LoggerFactory.getLogger("AuditLogger");

    private static final int MAX_FAILED_ATTEMPTS = 5;
    private static final long FAILURE_WINDOW_MS = 5 * 60 * 1000L;
    private static final int MAX_TRACKED_USERS = 10_000;

    private final UnsecureDAO unsecureDAO;
    private final TwoFactorService twoFactorService;
    private final IHmdmSessionProvider sessionProvider;
    private final BaseIPFilter remoteAddrResolver;
    private final Map<Integer, FailureRecord> failedAttempts = new HashMap<>();
    private final Striped<Lock> accountLocks = Striped.lock(64);
    private final Clock clock;

    private static final class FailureRecord {
        int count;
        final long windowStartMs;
        boolean verifying;
        FailureRecord(long now) { windowStartMs = now; }
    }

    public TwoFactorResource(
            UnsecureDAO unsecureDAO,
            TwoFactorService twoFactorService,
            IHmdmSessionProvider sessionProvider) {
        this(unsecureDAO, twoFactorService, sessionProvider, "", "X-Real-IP");
    }

    @Inject
    public TwoFactorResource(
            UnsecureDAO unsecureDAO,
            TwoFactorService twoFactorService,
            @Named("session.class") IHmdmSessionProvider sessionProvider,
            @Named("proxy.addresses") String proxyIps,
            @Named("proxy.ip.header") String ipHeader) {
        this(unsecureDAO, twoFactorService, sessionProvider, proxyIps, ipHeader, Clock.systemUTC());
    }

    TwoFactorResource(UnsecureDAO unsecureDAO, TwoFactorService twoFactorService,
                      IHmdmSessionProvider sessionProvider, String proxyIps, String ipHeader, Clock clock) {
        this.unsecureDAO = unsecureDAO;
        this.twoFactorService = twoFactorService;
        this.sessionProvider = sessionProvider;
        this.clock = clock;
        String resolvedHeader = (ipHeader != null && !ipHeader.isEmpty()) ? ipHeader : "X-Real-IP";
        this.remoteAddrResolver = new BaseIPFilter("", proxyIps == null ? "" : proxyIps, resolvedHeader);
    }

    @Operation(summary = "Check two-factor authentication availability")
    @GET
    @Path("/license")
    @Produces(MediaType.APPLICATION_JSON)
    public Response checkLicense() {
        return Response.OK(Map.of("valid", true));
    }

    @Operation(summary = "Generate TOTP enrollment QR code for the authenticated user")
    @GET
    @Path("/qr/{userId}")
    @Produces("image/png")
    public jakarta.ws.rs.core.Response getQrCode(@PathParam("userId") int userId) {
        User currentUser = SecurityContext.get().getCurrentUser().orElse(null);
        if (currentUser == null || currentUser.getId() == null || currentUser.getId() != userId) {
            return jakarta.ws.rs.core.Response.status(jakarta.ws.rs.core.Response.Status.FORBIDDEN).build();
        }

        User dbUser = this.unsecureDAO.findById(userId);
        if (!sameGeneration(currentUser, dbUser) || dbUser.isTwoFactorAccepted()) {
            return jakarta.ws.rs.core.Response.status(jakarta.ws.rs.core.Response.Status.FORBIDDEN).build();
        }

        try {
            String protectedSecret = dbUser.getTwoFactorSecret();
            if (dbUser.getTwoFactorSecret() == null || dbUser.getTwoFactorSecret().isBlank()) {
                protectedSecret = this.twoFactorService.protectSecret(this.twoFactorService.generateSecret());
            }
            dbUser = this.unsecureDAO.initializeTwoFactorSecret(dbUser, protectedSecret);
            if (dbUser == null) return jakarta.ws.rs.core.Response.status(403).build();
            String rawSecret = this.twoFactorService.unprotectSecret(dbUser.getTwoFactorSecret());

            String otpAuthUri = this.twoFactorService.buildOtpAuthUri(dbUser.getLogin(), rawSecret);
            byte[] pngBytes = this.twoFactorService.generateQrPng(otpAuthUri);

            return jakarta.ws.rs.core.Response.ok(pngBytes, "image/png")
                    .header("Cache-Control", "no-store, no-cache, must-revalidate")
                    .header("Pragma", "no-cache")
                    .build();
        } catch (Exception e) {
            log.error("Failed to generate TOTP QR code for userId={}", userId);
            return jakarta.ws.rs.core.Response.serverError().build();
        }
    }

    @Operation(summary = "Verify TOTP code for the authenticated user")
    @GET
    @Path("/verify/{userId}/{code}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response verifyCode(
            @PathParam("userId") int userId,
            @PathParam("code") String code,
            @Context HttpServletRequest req,
            @Context HttpServletResponse resp) {
        User currentUser = SecurityContext.get().getCurrentUser().orElse(null);
        if (currentUser == null || currentUser.getId() == null || currentUser.getId() != userId) {
            return Response.PERMISSION_DENIED();
        }

        Lock lock = accountLocks.get(userId);
        lock.lock();
        try {
        FailureRecord record;
        synchronized (failedAttempts) {
            long now = clock.millis();
            record = failedAttempts.get(userId);
            if (record != null && now - record.windowStartMs >= FAILURE_WINDOW_MS) {
                failedAttempts.remove(userId);
                record = null;
            }
            if (record == null) {
                if (failedAttempts.size() >= MAX_TRACKED_USERS) {
                    failedAttempts.entrySet().removeIf(e -> !e.getValue().verifying
                            && now - e.getValue().windowStartMs >= FAILURE_WINDOW_MS);
                }
                if (failedAttempts.size() >= MAX_TRACKED_USERS) return Response.ERROR("form.two.factor.auth.retry.later");
                record = new FailureRecord(now);
                failedAttempts.put(userId, record);
            }
            if (record.count >= MAX_FAILED_ATTEMPTS) return Response.ERROR("form.two.factor.auth.retry.later");
            record.verifying = true;
        }
        User dbUser = this.unsecureDAO.findById(userId);
        if (!sameGeneration(currentUser, dbUser) || dbUser.getTwoFactorSecret() == null || dbUser.getTwoFactorSecret().isBlank()) {
            return Response.ERROR("form.two.factor.auth.code.invalid");
        }

        if (!this.twoFactorService.verifyCode(dbUser.getTwoFactorSecret(), code)) {
            int failures;
            synchronized (failedAttempts) {
                failures = ++record.count;
            }
            String clientIp = (req != null && req.getRemoteAddr() != null)
                    ? this.remoteAddrResolver.getRemoteAddr(req)
                    : "";
            auditLogger.info(
                    "createTime={}, userId={}, login='{}', ipAddress='{}', action='plugin.audit.action.twofactor.verify', errorCode='1', payload='Method: GET\\nURI: /rest/private/plugin-twofactor/verify'",
                    clock.millis(),
                    userId,
                    sanitizeLogValue(dbUser.getLogin()),
                    sanitizeLogValue(clientIp)
            );
            if (failures >= MAX_FAILED_ATTEMPTS) {
                log.warn("Too many failed 2FA attempts for userId={}; invalidating pending session", userId);
                IHmdmSession session = this.sessionProvider.getSession(req);
                if (session != null) {
                    session.invalidate();
                }
                this.sessionProvider.invalidateSession(req, resp);
            }
            return Response.ERROR("form.two.factor.auth.code.invalid");
        }

        IHmdmSession session = this.sessionProvider.getSession(req);
        if (session == null || !session.isTwoFactorNeeded() || !sameGeneration(dbUser, session.getUser())) {
            return Response.PERMISSION_DENIED();
        }
        // NativeSessionProvider returns a fresh wrapper for the same servlet session.
        HttpSession nativeSession = session instanceof NativeSession ? req.getSession(false) : null;
        User accepted = this.unsecureDAO.acceptTwoFactor(dbUser);
        if (accepted == null) return Response.PERMISSION_DENIED();
        IHmdmSession currentSession = this.sessionProvider.getSession(req);
        boolean sameSession = nativeSession != null
                ? req.getSession(false) == nativeSession : currentSession == session;
        if (!sameSession || currentSession == null || !currentSession.isTwoFactorNeeded()
                || !sameGeneration(accepted, currentSession.getUser())) return Response.PERMISSION_DENIED();
        accepted.setTwoFactor(false);
        accepted.setTwoFactorSecret(null);
        currentSession.setUser(accepted);
        currentSession.setTwoFactorNeeded(false);
        synchronized (failedAttempts) { failedAttempts.remove(userId); }
        return Response.OK();
        } finally {
            synchronized (failedAttempts) {
                FailureRecord current = failedAttempts.get(userId);
                if (current != null) {
                    current.verifying = false;
                    if (current.count == 0) {
                        failedAttempts.remove(userId);
                    }
                }
            }
            lock.unlock();
        }
    }

    private static boolean sameGeneration(User expected, User current) {
        return current != null && Objects.equals(expected.getId(), current.getId())
                && expected.getCustomerId() == current.getCustomerId() && !current.isPasswordReset()
                && expected.getAuthToken() != null && !expected.getAuthToken().isBlank()
                && Objects.equals(expected.getAuthToken(), current.getAuthToken());
    }

    private static String sanitizeLogValue(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("\\", "\\\\")
                .replace("\r", "\\r")
                .replace("\n", "\\n");
    }
}
