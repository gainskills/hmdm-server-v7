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

package com.hmdm.plugins.push.guice.module;

import com.google.inject.Inject;
import com.hmdm.notification.PushService;
import com.hmdm.notification.persistence.domain.PushMessage;
import com.hmdm.persistence.DeviceDAO;
import com.hmdm.persistence.UnsecureDAO;
import com.hmdm.persistence.domain.Device;
import com.hmdm.persistence.domain.DeviceSearchRequest;
import com.hmdm.plugin.PluginTaskModule;
import com.hmdm.plugins.push.persistence.PushDAO;
import com.hmdm.plugins.push.persistence.PushScheduleDAO;
import com.hmdm.plugins.push.persistence.domain.PluginPushMessage;
import com.hmdm.plugins.push.persistence.domain.PluginPushSchedule;
import com.hmdm.rest.json.Response;
import com.hmdm.security.SecurityContext;
import com.hmdm.util.BackgroundTaskRunnerService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Calendar;
import java.util.LinkedList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * <p>A module used for initializing the tasks to be executed in background.</p>
 *
 * @author isv
 */
public class PushScheduleTaskModule implements PluginTaskModule {

    private static final Logger logger = LoggerFactory.getLogger(PushScheduleTaskModule.class);

    /**
     * <p>An interface to push message records persistence.</p>
     */
    private PushDAO pushDAO;

    /**
     * <p>An interface to persistence layer.</p>
     */
    private final UnsecureDAO unsecureDAO;

    /**
     * <p>An interface to persistence layer.</p>
     */
    private final PushScheduleDAO pushScheduleDAO;

    /**
     * <p>An interface to notification services.</p>
     */
    private PushService pushService;

    /**
     * <p>A runner for the repeatable tasks.</p>
     */
    private final BackgroundTaskRunnerService taskRunner;

    private final AtomicLong lastProcessedMinute = new AtomicLong(-1);

    /**
     * <p>Constructs new <code>DeviceInfoTaskModule</code> instance. This implementation does nothing.</p>
     */
    @Inject
    public PushScheduleTaskModule(
            PushDAO pushDAO,
            UnsecureDAO unsecureDAO,
            PushScheduleDAO pushScheduleDAO,
            PushService pushService,
            BackgroundTaskRunnerService taskRunner) {
        this.pushDAO = pushDAO;
        this.unsecureDAO = unsecureDAO;
        this.pushScheduleDAO = pushScheduleDAO;
        this.pushService = pushService;
        this.taskRunner = taskRunner;
    }

    /**
     * <p>Initializes this module. Schedules the task for sending scheduled messages.</p>
     */
    @Override
    public void init() {
        // Poll every 30s and deduplicate by wall-clock minute so scheduler jitter cannot skip a minute.
        taskRunner.submitRepeatableTask(this::sendScheduledMessages, 30, 30, TimeUnit.SECONDS);
    }


    /**
     * <p>Retrieves scheduled messages from the database and sends them.</p>
     */
    public void sendScheduledMessages() {
        try {
            Calendar now = Calendar.getInstance();
            long currentMinute = now.getTimeInMillis() / 60_000L;
            if (lastProcessedMinute.get() == currentMinute) {
                return;
            }
            List<PluginPushSchedule> taskList = pushScheduleDAO.findMatchingTime(now);
            lastProcessedMinute.set(currentMinute);
            taskList.forEach(this::sendScheduledMessage);
        } catch (Exception e) {
            logger.error("Failed to process scheduled push messages", e);
        }
    }

    public void sendScheduledMessage(PluginPushSchedule task) {
        if (task == null || task.getScope() == null) {
            return;
        }
        List<PluginPushMessage> messages = new LinkedList<>();
        List<Device> devices = new LinkedList<>();
        logger.info("Processing scheduled message: type {}, customer {}, scope {}, device {}, group {}, config {}",
                task.getMessageType(), task.getCustomerId(), task.getScope(),
                task.getDeviceId(), task.getGroupId(), task.getConfigurationId());

        if ("device".equals(task.getScope())) {
            Device target = task.getDeviceId() > 0 ? unsecureDAO.getDeviceById(task.getDeviceId()) : null;
            if (target == null || target.getCustomerId() != task.getCustomerId()) {
                logger.warn("Skipping scheduled push for missing or foreign device id {}", task.getDeviceId());
                return;
            }
            PluginPushMessage message = new PluginPushMessage();
            message.setDeviceId(task.getDeviceId());
            messages.add(message);
        } else if ("group".equals(task.getScope())) {
            devices = unsecureDAO.getAllGroupDevices(task.getGroupId(), task.getCustomerId());
        } else if ("configuration".equals(task.getScope())) {
            devices = unsecureDAO.getAllConfigurationDevices(task.getConfigurationId(), task.getCustomerId());
        } else {
            devices = unsecureDAO.getAllCustomerDevices(task.getCustomerId());
        }

        for (Device device : devices) {
            PluginPushMessage message = new PluginPushMessage();
            message.setDeviceId(device.getId());
            messages.add(message);
        }

        for (PluginPushMessage message : messages) {
            message.setCustomerId(task.getCustomerId());
            message.setMessageType(task.getMessageType());
            if (task.getPayload() != null && !task.getPayload().trim().isEmpty()) {
                message.setPayload(task.getPayload());
            }
            message.setTs(System.currentTimeMillis());
            sendSingleMessage(message);
        }

    }

    private boolean sendSingleMessage(PluginPushMessage message) {
        logger.info("Sending Push message {} to device {}", message.getMessageType(), message.getDeviceId());
        try {
            this.pushDAO.insertRawMessage(message);

            PushMessage pushMessage = new PushMessage();
            pushMessage.setDeviceId(message.getDeviceId());
            pushMessage.setMessageType(message.getMessageType());
            pushMessage.setPayload(message.getPayload());

            this.pushService.send(pushMessage);

            return true;

        } catch (Exception e) {
            logger.error("Unexpected error when sending a Push message to {}", message.getDeviceId(), e);
            return false;
        }
    }
}
