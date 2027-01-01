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

package com.hmdm.event;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.hmdm.util.BackgroundTaskRunnerService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.BooleanSupplier;

/**
 * <p>A service to be used for establishing the communication </p>
 *
 * @author isv
 */
@Singleton
public class EventService {

    private static final Logger logger = LoggerFactory.getLogger(EventService.class);

    /**
     * <p>A mapping from the types of event objects and respective listeners for the events of those types.</p>
     */
    private final ConcurrentMap<EventType, List<EventListener<? extends Event>>> eventListeners;

    /**
     * <p>A runner for the tasks notifying listeners on new events.</p>
     */
    private final BackgroundTaskRunnerService taskRunner;
    private final ConcurrentMap<Event, Integer> pendingStatuses = new ConcurrentHashMap<>();
    private volatile Runnable recoverStatuses = () -> {};
    private volatile BooleanSupplier scanning = () -> false;

    public void setStatusRecovery(Runnable recoverStatuses, BooleanSupplier scanning) {
        this.recoverStatuses = recoverStatuses;
        this.scanning = scanning;
    }

    public boolean isScanningStatuses() {
        return scanning.getAsBoolean();
    }

    public Set<Event> pendingStatuses() {
        return Set.copyOf(pendingStatuses.keySet());
    }

    private void complete(List<? extends Event> events) {
        events.forEach(event -> pendingStatuses.computeIfPresent(event, (key, count) -> count == 1 ? null : count - 1));
    }

    /**
     * <p>Constructs new <code>EventService</code> instance. This implementation does nothing.</p>
     */
    @Inject
    public EventService(BackgroundTaskRunnerService taskRunner) {
        this.taskRunner = taskRunner;
        final ConcurrentMap<EventType, List<EventListener<? extends Event>>> tmp = new ConcurrentHashMap<>();
        for (EventType eventType : EventType.values()) {
            tmp.put(eventType, new CopyOnWriteArrayList<>());
        }
        this.eventListeners = tmp;
    }

    /**
     * <p>Registers specified listeners for receiving fired events.</p>
     *
     * @param listener a listener to be registered to service.
     */
    public void addEventListener(@NotNull EventListener<? extends Event> listener) {
        this.eventListeners.get(listener.getSupportedEventType()).add(listener);
    }

    // Keep one queue entry per listener even when a single save changes hundreds of assignments.
    public void fireConfigurationUpdates(Set<Integer> configurationIds) {
        if (configurationIds == null || configurationIds.isEmpty()) return;
        dispatch(EventType.CONFIGURATION_UPDATED, configurationIds.stream().map(ConfigurationUpdatedEvent::new).toList());
    }

    public void fireEvent(final Event event) {
        dispatch(event.getType(), List.of(event));
    }

    @SuppressWarnings("unchecked")
    private <T extends Event> void dispatch(EventType type, List<T> events) {
        boolean status = type == EventType.CONFIGURATION_UPDATED || type == EventType.DEVICE_INFO_UPDATED;
        for (var listener : eventListeners.get(type)) {
            var target = (EventListener<T>) listener;
            try {
                if (!status) {
                    var task = new HandleEventTask<>(events.getFirst(), target);
                    if (events.getFirst() instanceof CustomerCreatedEvent created) {
                        taskRunner.submitCustomerInitialization(created.getCustomer().getId(), task);
                    } else {
                        taskRunner.submitTask(task);
                    }
                    continue;
                }
                events.forEach(event -> pendingStatuses.merge(event, 1, Integer::sum));
                taskRunner.submitTask(() -> {
                    try {
                        for (T event : events) {
                            if (Thread.currentThread().isInterrupted()) return;
                            try {
                                target.onEvent(event);
                            } catch (RuntimeException e) {
                                logger.error("Failed to process event of type {}", type, e);
                            }
                        }
                    } finally {
                        complete(events);
                    }
                });
            } catch (RejectedExecutionException e) {
                if (status) {
                    recoverStatuses.run();
                    complete(events);
                }
                logger.error("Could not enqueue {} events of type {}", events.size(), type, e);
            }
        }
    }
}
