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

package com.hmdm.notification.rest;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import jakarta.inject.Singleton;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.core.Context;
import com.hmdm.notification.persistence.NotificationDAO;
import com.hmdm.notification.persistence.domain.PushMessage;
import com.hmdm.notification.rest.json.PlainPushMessage;
import com.hmdm.persistence.UnsecureDAO;
import com.hmdm.persistence.domain.Device;
import com.hmdm.rest.json.Response;
import com.hmdm.util.CryptoUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.Collectors;

/**
 * <p>A resource to be used for publishing/receiving the notification messages.</p>
 *
 * @author isv
 */
@Tag(name = "Notifications")
@Singleton
@Path("/notifications")
public class NotificationResource {

    private static final Logger log = LoggerFactory.getLogger(NotificationResource.class);
    private UnsecureDAO unsecureDAO;
    private NotificationDAO notificationDAO;
    private boolean secureEnrollment;
    private String hashSecret;

    private static final String HEADER_SIGNATURE = "X-Request-Signature";

    /**
     * <p>A constructor required by Swagger.</p>
     */
    public NotificationResource() {
    }

    /**
     * <p>Constructs new <code>NotificationResource</code> instance. This implementation does nothing.</p>
     */
    @Inject
    public NotificationResource(UnsecureDAO unsecureDAO, NotificationDAO notificationDAO,
                                @Named("secure.enrollment") boolean secureEnrollment,
                                @Named("hash.secret") String hashSecret) {
        this.unsecureDAO = unsecureDAO;
        this.notificationDAO = notificationDAO;
        this.secureEnrollment = secureEnrollment;
        this.hashSecret = hashSecret;
    }

    // =================================================================================================================
    @Operation(
            summary = "Get device notifications",                 // value ->
            description = "Gets the notifications for device from the MDM server." // notes ->
    )
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(
                    mediaType = "application/json",
                    array = @ArraySchema(schema = @Schema(implementation = PlainPushMessage.class))
            )
    )
    @Path("/device/{deviceNumber}")
    @GET
    @Produces(MediaType.APPLICATION_JSON)
    public Response getPushMessages(@PathParam("deviceNumber")
                                        @Parameter(description = "An identifier of device within MDM server",
                                                required = true)
                                                String deviceNumber,
                                    @Context HttpServletRequest request) {
        log.debug("#getPushMessages: deviceNumber = {}", deviceNumber);
        // Pending messages are marked delivered here, so only the device itself may fetch them
        // (same signature as for long polling: SHA1 of the secret and the request path)
        if (secureEnrollment && !isSignatureValid(request.getHeader(HEADER_SIGNATURE), request.getRequestURI(), hashSecret)) {
            log.warn("Wrong or missing signature for push request from device {}", deviceNumber);
            return Response.PERMISSION_DENIED();
        }
        try {
            Device dbDevice = this.unsecureDAO.getDeviceByNumber(deviceNumber);
            if (dbDevice == null) {
                dbDevice = this.unsecureDAO.getDeviceByOldNumber(deviceNumber);
            }
            if (dbDevice != null) {
                List<PushMessage> messages = this.notificationDAO.getPendingMessagesForDelivery(dbDevice.getId());
                log.info("Delivering {} push-messages to device '{}'", messages.size(), deviceNumber);

                final List<PlainPushMessage> messagesToDeliver
                        = messages.stream().map(PlainPushMessage::new).collect(Collectors.toList());
                return Response.OK(messagesToDeliver);
            } else {
                return Response.DEVICE_NOT_FOUND_ERROR();
            }
        } catch (org.apache.ibatis.exceptions.TooManyResultsException ambiguous) {
            return Response.DEVICE_NOT_FOUND_ERROR();
        } catch (Exception e) {
            log.error("Unexpected error when querying for pending messages for device: {}", deviceNumber, e);
            return Response.INTERNAL_ERROR();
        }
    }

    /**
     * <p>Checks the device signature: SHA1 of the secret and the decoded request path, as in
     * <code>LongPollingServlet</code>.</p>
     */
    static boolean isSignatureValid(String signature, String requestUri, String hashSecret) {
        if (signature == null || requestUri == null) {
            return false;
        }
        try {
            String path = URLDecoder.decode(requestUri.replace("+", "%2B"), StandardCharsets.UTF_8);
            return CryptoUtil.checkRequestSignature(signature, hashSecret + path);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
