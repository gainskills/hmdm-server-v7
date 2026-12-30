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

package com.hmdm.guice.module;

import com.google.inject.Inject;
import com.hmdm.event.EventService;
import com.hmdm.persistence.ConfigurationUpdatedEventListener;
import com.hmdm.persistence.DeviceInfoUpdatedEventListener;
import com.hmdm.persistence.mapper.DeviceMapper;
import com.hmdm.service.DeviceStatusService;
import com.hmdm.util.BackgroundTaskRunnerService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * <p>$</p>
 */
public class EventListenerModule {

    private final EventService eventService;
    private final ConfigurationUpdatedEventListener configurationListener;
    private final DeviceStatusService deviceStatusService;

    // While a scan is running, one more pass covers every rejection since it began.
    private final ThreadPoolExecutor executorService = new ThreadPoolExecutor(
            1, 1, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(1), new ThreadPoolExecutor.DiscardPolicy());

    private static final Logger logger = LoggerFactory.getLogger(EventListenerModule.class);


    /**
     * <p>Constructs new <code>EventListenerModule</code> instance. This implementation does nothing.</p>
     */
    @Inject
    public EventListenerModule(EventService eventService, DeviceMapper deviceMapper, DeviceStatusService deviceStatusService) {
        this.eventService = eventService;
        this.configurationListener = new ConfigurationUpdatedEventListener(deviceMapper, deviceStatusService);
        this.deviceStatusService = deviceStatusService;
    }

    public void init() {
        this.eventService.addEventListener(new DeviceInfoUpdatedEventListener(deviceStatusService));
        this.eventService.addEventListener(configurationListener);

        eventService.setStatusRecovery(this::requestScan,
                () -> executorService.getTaskCount() > executorService.getCompletedTaskCount());
        requestScan();
    }

    private void requestScan() {
        executorService.execute(() -> {
            try {
                configurationListener.scan(null, () -> executorService.isShutdown() || Thread.currentThread().isInterrupted());
            } catch (RuntimeException e) {
                logger.error("Device status scan failed", e);
            }
        });
    }

    public void shutdown() {
        executorService.shutdownNow();
        BackgroundTaskRunnerService.shutdownExecutor(executorService);
    }

}
