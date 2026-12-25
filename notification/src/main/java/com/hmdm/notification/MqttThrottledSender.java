package com.hmdm.notification;

import com.google.common.util.concurrent.RateLimiter;
import com.hivemq.client.mqtt.mqtt3.Mqtt3BlockingClient;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import jakarta.inject.Singleton;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Singleton
public class MqttThrottledSender implements Runnable {

    private final BlockingQueue<MqttEnvelope> queue = new LinkedBlockingQueue<>(10_000);
    private final RateLimiter overflowWarnings = RateLimiter.create(1.0 / 30);
    private final RateLimiter disconnectWarnings = RateLimiter.create(1.0 / 30);
    private final long mqttDelay;
    private volatile Mqtt3BlockingClient mqttClient;
    private static final Logger log = LoggerFactory.getLogger(MqttThrottledSender.class);

    /** Retained for plugins compiled against the original sender. */
    @Deprecated
    public MqttThrottledSender() {
        this(0);
    }

    @Inject
    public MqttThrottledSender(@Named("mqtt.message.delay") long mqttDelay) {
        this.mqttDelay = mqttDelay;
    }

    public void setClient(Mqtt3BlockingClient mqttClient) {
        this.mqttClient = mqttClient;
    }

    public void send(MqttEnvelope msg) {
        offer(msg);
    }

    boolean offer(MqttEnvelope msg) {
        var client = mqttClient;
        if (stopped || client == null || !client.getState().isConnected()) {
            if (!stopped && client != null && disconnectWarnings.tryAcquire()) {
                log.warn("MQTT client disconnected (state={}), dropping queued command for {} (warnings limited to once per 30 seconds)",
                        client.getState(), msg.getAddress());
            }
            return false;
        }
        if (queue.offer(msg)) return true;
        if (overflowWarnings.tryAcquire()) {
            log.warn("MQTT queue full, dropping incoming commands (warnings limited to once per 30 seconds)");
        }
        return false;
    }

    private volatile boolean stopped;
    private volatile Thread worker;

    public void shutdown() {
        stopped = true;
        Thread current = worker;
        if (current != null) current.interrupt();
    }

    @Override
    public void run() {
        worker = Thread.currentThread();
        log.info("Push message sending throttled, delay={}ms", mqttDelay);
        while (!stopped && !Thread.currentThread().isInterrupted()) {
            try {
                var client = mqttClient;
                if (client == null || !client.getState().isConnected()) {
                    if (client != null && !queue.isEmpty() && disconnectWarnings.tryAcquire()) {
                        log.warn("MQTT client disconnected (state={}), pausing throttled queue drain (warnings limited to once per 30 seconds)",
                                client.getState());
                    }
                    Thread.sleep(500);
                    continue;
                }
                MqttEnvelope msg = queue.take();
                client = mqttClient;
                if (client == null || !client.getState().isConnected()) {
                    queue.offer(msg);
                    continue;
                }
                try {
                    // A lost QoS 2 acknowledgement leaves delivery uncertain. A fresh
                    // publish would be a different transaction and could repeat a command.
                    client.publishWith()
                            .topic(msg.getAddress())
                            .payload(msg.getPayload())
                            .qos(msg.getQos())
                            .send();
                    if (!stopped && mqttDelay > 0) Thread.sleep(mqttDelay);
                } catch (RuntimeException e) {
                    log.error("MQTT delivery to {} uncertain, skipping retry", msg.getAddress(), e);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }
}
