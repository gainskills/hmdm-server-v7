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

import com.hmdm.notification.PushService;
import com.hmdm.notification.persistence.domain.PushMessage;
import com.hmdm.persistence.DeviceDAO;
import com.hmdm.persistence.GroupDAO;
import com.hmdm.persistence.domain.Device;
import com.hmdm.persistence.domain.Group;
import com.hmdm.rest.json.PushRequest;
import com.hmdm.rest.json.Response;
import com.hmdm.security.SecurityContext;
import com.hmdm.security.SecurityException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.function.Consumer;

/**
 * <p>A resource providing interface to send Push messages.</p>
 *
 * @author isv
 */
@Tag(name= "Push API")
@Path("/private/push")
@Singleton
public class PushApiResource {

    private static final Logger logger = LoggerFactory.getLogger(PushApiResource.class);

    /**
     * <p>An interface to notification services.</p>
     */
    private PushService pushService;

    private DeviceDAO deviceDAO;

    private GroupDAO groupDAO;

    public PushApiResource() {
    }

    /**
     * <p>Constructs new <code>PushApiResource</code> instance. This implementation does nothing.</p>
     */
    @Inject
    public PushApiResource(PushService pushService, DeviceDAO deviceDAO, GroupDAO groupDAO) {
        this.pushService = pushService;
        this.deviceDAO = deviceDAO;
        this.groupDAO = groupDAO;
    }

    /**
     * <p>Sends a Push message to devices.</p>
     *
     * @param pushRequest A command to send a Push message.
     * @return a response to client.
     */
    // =================================================================================================================
    @Operation(
            summary = "Send a Push message",
            description = "Sends a Push message to specified devices.",
            security = @SecurityRequirement(name = "Bearer Token")
    )
    @POST
    @Produces(MediaType.APPLICATION_JSON)
    @Consumes(MediaType.APPLICATION_JSON)
    public Response sendPush(PushRequest pushRequest) {
        final boolean canSendMessages = SecurityContext.get().hasPermission("push_api");

        if (!canSendMessages) {
            logger.error("Unauthorized attempt to send a message",
                    SecurityException.onCustomerDataAccessViolation(0, "message"));
            return Response.PERMISSION_DENIED();
        }

        Consumer<Device> send = device -> pushService.send(
                new PushMessage(pushRequest.getMessageType(), pushRequest.getPayload(), device.getId()), device);
        if (Boolean.TRUE.equals(pushRequest.getBroadcast())) {
            deviceDAO.forEachPushTarget(null, null, send);
        } else {
            // Resolve explicit targets before delivery so an access failure cannot cause a partial send.
            var groups = new LinkedHashSet<Integer>();
            var devices = new LinkedHashMap<Integer, Device>();
            if (pushRequest.getGroups() != null) {
                for (String name : pushRequest.getGroups()) {
                    Group group = groupDAO.getGroupByName(name);
                    if (group != null) groups.add(group.getId());
                    else logger.warn("Push group not found: {}", name);
                }
            }
            if (pushRequest.getDeviceNumbers() != null) {
                for (String number : pushRequest.getDeviceNumbers()) {
                    Device device = deviceDAO.getDeviceByNumber(number);
                    if (device != null) devices.put(device.getId(), device);
                    else logger.warn("Push device not found: {}", number);
                }
            }
            // The group query returns each device once, even across overlapping memberships.
            deviceDAO.forEachGroupPushTarget(groups, device -> {
                devices.remove(device.getId());
                send.accept(device);
            });
            devices.values().forEach(send);
        }
        return Response.OK();

    }

}
