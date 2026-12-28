package com.hmdm.notification;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.google.inject.name.Named;
import com.hmdm.notification.persistence.domain.PushMessage;
import com.hmdm.persistence.ConfigurationDAO;
import com.hmdm.persistence.DeviceDAO;
import com.hmdm.persistence.domain.Configuration;
import com.hmdm.persistence.domain.Device;

import java.util.Objects;
import java.util.function.Consumer;
import com.hmdm.security.SecurityException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Singleton
public class PushService {

    private static final Logger logger = LoggerFactory.getLogger(PushService.class);
    private final PushSender pushSenderMqtt;
    private final PushSender pushSenderPolling;
    private final ConfigurationDAO configurationDAO;
    private final DeviceDAO deviceDAO;

    @Inject
    public PushService(@Named("MQTT") PushSender pushSenderMqtt, @Named("Polling") PushSender pushSenderPolling,
                       ConfigurationDAO configurationDAO, DeviceDAO deviceDAO) {
        this.pushSenderMqtt = pushSenderMqtt;
        this.pushSenderPolling = pushSenderPolling;
        this.configurationDAO = configurationDAO;
        this.deviceDAO = deviceDAO;
    }

    /** A successful dispatch means the server accepted the work, not a device acknowledgement. */
    public static boolean dispatch(DeviceDAO devices, String scope, String number, Integer groupId,
                                   Integer configurationId, Consumer<Device> send) {
        class Dispatch implements Consumer<Device> {
            boolean failed;

            @Override
            public void accept(Device device) {
                try {
                    send.accept(device);
                } catch (SecurityException denied) {
                    throw denied;
                } catch (RuntimeException failure) {
                    // Other devices may already have received the command. Never replay the batch.
                    if (!failed) logger.error("Dispatch failed for device {}", device.getId(), failure);
                    failed = true;
                }
            }
        }
        Dispatch dispatch = new Dispatch();
        switch (scope) {
            case "device" -> {
                if (number == null) return false;
                Device device = devices.getDeviceByNumber(number);
                if (device == null) return false;
                dispatch.accept(device);
            }
            case "group" -> {
                if (groupId == null || groupId <= 0) return false;
                devices.forEachPushTarget(groupId, null, dispatch);
            }
            case "configuration" -> {
                if (configurationId == null || configurationId <= 0) return false;
                devices.forEachPushTarget(null, configurationId, dispatch);
            }
            case "all" -> devices.forEachPushTarget(null, null, dispatch);
            default -> { return false; }
        }
        return !dispatch.failed;
    }

    // Use both ways to send a message, because the decision how to receive messages is done on the device (configuration)
    public int send(PushMessage message) {
        return send(message, null);
    }

    public int send(PushMessage message, Device target) {
        if (target != null && !Objects.equals(target.getId(), message.getDeviceId())) {
            throw new IllegalArgumentException("Push target does not match message device");
        }
        if (target != null && pushSenderMqtt instanceof PushSenderMqtt mqtt) {
            mqtt.send(message, target);
        } else {
            pushSenderMqtt.send(message);
        }
        return pushSenderPolling.send(message);
    }

    /**
     * <p>Sends the messages on configuration update for the devices related to specified configuration.</p>
     *
     * @param configurationId an ID of updated configuration.
     */
    public void notifyDevicesOnUpdate(Integer configurationId) {
        final Configuration configuration = this.configurationDAO.getConfigurationById(configurationId);
        if (configuration != null) {
            deviceDAO.forEachConfigurationPushTarget(configurationId,
                    device -> sendSimpleMessage(device, PushMessage.TYPE_CONFIG_UPDATED));
        }
    }

    /**
     * <p>Sends the message on application settings update to specified device.</p>
     *
     * @param deviceId an ID of device to be notified.
     */
    public void notifyDeviceOnSettingUpdate(Integer deviceId) {
        sendSimpleMessage(deviceId, PushMessage.TYPE_CONFIG_UPDATED);
    }

    /**
     * <p>Sends the message on application settings update to specified device.</p>
     *
     * @param deviceId an ID of device to be notified.
     */
    public void notifyDeviceOnApplicationSettingUpdate(Integer deviceId) {
        sendSimpleMessage(deviceId, PushMessage.TYPE_APP_CONFIG_UPDATED);
    }

    /**
     * <p>Sends the simple message of a certain type to specified device.</p>
     *
     * @param deviceId an ID of device to be notified.
     * @param messageType Message type
     */
    public void sendSimpleMessage(Integer deviceId, String messageType) {
        final Device dbDevice = this.deviceDAO.getDeviceById(deviceId);
        if (dbDevice != null) {
            sendSimpleMessage(dbDevice, messageType);
        }
    }

    /** Use an already authorized target from a device lookup or a scoped batch. */
    public void sendSimpleMessage(Device device, String messageType) {
        send(new PushMessage(messageType, null, device.getId()), device);
    }
}
