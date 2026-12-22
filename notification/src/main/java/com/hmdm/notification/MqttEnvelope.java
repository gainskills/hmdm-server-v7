package com.hmdm.notification;

import com.hivemq.client.mqtt.datatypes.MqttQos;

public class MqttEnvelope {
    private final String address;
    private final byte[] payload;
    private final MqttQos qos;

    public MqttEnvelope(String address, byte[] payload, MqttQos qos) {
        this.address = address;
        this.payload = payload;
        this.qos = qos;
    }

    public byte[] getPayload() {
        return payload;
    }

    public MqttQos getQos() {
        return qos;
    }

    public String getAddress() {
        return address;
    }
}
