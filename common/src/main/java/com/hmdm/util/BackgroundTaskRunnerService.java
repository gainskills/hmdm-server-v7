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

package com.hmdm.util;

import com.google.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * <p>A service used for running the standalone tasks in background.</p>
 *
 * @author isv
 */
@Singleton
public class BackgroundTaskRunnerService {

    private final static Logger logger = LoggerFactory.getLogger(BackgroundTaskRunnerService.class);

    /**
     * <p>An executor for the tasks to be executed in background.</p>
     */
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(
            10, 10, 0L, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(256));

    /**
     * <p>An executor for the repeatable tasks to be executed in background.</p>
     */
    private final ScheduledThreadPoolExecutor scheduledExecutor
            = (ScheduledThreadPoolExecutor) Executors.newScheduledThreadPool(4);
    private final Semaphore pendingInitializationRetries = new Semaphore(16);

    /**
     * <p>Constructs new <code>BackgroundTaskRunnerService</code> instance. This implementation does nothing.</p>
     */
    public BackgroundTaskRunnerService() {
    }

    public void shutdown() {
        shutdownExecutor(scheduledExecutor);
        shutdownExecutor(executor);
    }

    /** Stops application-owned workers on WAR destruction, without an unbounded wait. */
    public static void shutdownExecutor(ExecutorService service) {
        service.shutdown();
        try {
            if (!service.awaitTermination(5, TimeUnit.SECONDS)) {
                service.shutdownNow();
                if (!service.awaitTermination(5, TimeUnit.SECONDS)) {
                    logger.warn("Background executor did not terminate after interruption");
                }
            }
        } catch (InterruptedException e) {
            service.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    /** Retry admission once after a short overload. Never run plugin code on the request or timer thread. */
    public void submitCustomerInitialization(Integer customerId, Runnable task) {
        try {
            submitTask(task);
        } catch (RejectedExecutionException busy) {
            if (executor.isShutdown() || !pendingInitializationRetries.tryAcquire()) throw busy;
            try {
                scheduledExecutor.schedule(() -> {
                    try {
                        submitTask(task);
                    } catch (RejectedExecutionException rejected) {
                        logger.error("Customer {} plugin initialization rejected after retry", customerId);
                    } finally {
                        pendingInitializationRetries.release();
                    }
                }, 1, TimeUnit.SECONDS);
            } catch (RejectedExecutionException stopped) {
                pendingInitializationRetries.release();
                throw stopped;
            }
        }
    }

    /** Only for finite writes whose actor and tenant have already been captured. */
    public void submitWrite(Runnable write) {
        try {
            submitTask(write);
        } catch (java.util.concurrent.RejectedExecutionException busy) {
            if (executor.isShutdown()) throw busy;
            wrapTask(write).run();
        }
    }

    private Runnable wrapTask(Runnable task) {
        return () -> {
            try {
                task.run();
            } catch (Throwable t) {
                logger.error("Uncaught exception in background task {}", task, t);
            }
        };
    }

    /**
     * <p>Submits the specified task for execution in the background thread.</p>
     *
     * @param task a task to be executed in background.
     */
    public void submitTask(Runnable task) {
        if (logger.isDebugEnabled()) logger.debug("Submitting task for execution: {}. The current state of executor: active tasks: {}, " +
                        "tasks count: {}, queue size: {}",
                task, executor.getActiveCount(), executor.getTaskCount(), executor.getQueue().size());
        // Fail explicitly on overload. Running arbitrary tasks inline could inherit the
        // request's security context or block forever in the MQTT worker.
        executor.execute(wrapTask(task));
    }

    /**
     * <p>Submits the specified task for repeatable execution in the background thread at specified periods.</p>
     *
     * @param task a task to be executed in background.
     * @param initialDelay the time to delay first execution.
     * @param period the period between successive executions.
     * @param unit the time unit of the initialDelay and period parameters.
     * @return a ScheduledFuture representing pending completion of the series of repeated tasks.
     */
    public Future<?> submitRepeatableTask(Runnable task, long initialDelay, long period, TimeUnit unit) {
        if (logger.isDebugEnabled()) logger.debug("Submitting task for repeatable execution: {}. The current state of scheduledExecutor: active tasks: {}, " +
                        "tasks count: {}, queue size: {}",
                task, scheduledExecutor.getActiveCount(), scheduledExecutor.getTaskCount(), scheduledExecutor.getQueue().size());
        return this.scheduledExecutor.scheduleAtFixedRate(wrapTask(task), initialDelay, period, unit);
    }


    /** Wait for the full delay after each execution, even when the task is slow. */
    public Future<?> submitFixedDelayTask(Runnable task, long initialDelay, long delay, TimeUnit unit) {
        return scheduledExecutor.scheduleWithFixedDelay(wrapTask(task), initialDelay, delay, unit);
    }
}
