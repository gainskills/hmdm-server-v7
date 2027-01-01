package com.hmdm.notification;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hmdm.notification.persistence.domain.PushMessage;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PushSenderMqttPayloadTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void commandContentIsOnlyInWirePayloads() throws Exception {
        var message = new PushMessage("custom", "private-content", 1);
        assertFalse(message.toString().contains("private-content"));
        assertEquals("private-content", MAPPER.readTree(message.toJsonString()).get("payload").asText());
        assertEquals("private-content", MAPPER.readTree(PushSenderMqtt.buildMqttPayload(message)).get("payload").asText());
    }

    @Test
    void preservesValidJsonObjectPayload() throws Exception {
        PushMessage msg = new PushMessage("textMessage", "{\"text\":\"hello\"}", 1);
        JsonNode root = MAPPER.readTree(PushSenderMqtt.buildMqttPayload(msg));
        assertEquals("textMessage", root.get("messageType").asText());
        assertTrue(root.get("payload").isObject());
        assertEquals("hello", root.get("payload").get("text").asText());
    }

    @Test
    void doesNotTruncatePlainTextStartingWithNumberOrBooleanOrEmpty() throws Exception {
        for (String plain : new String[] { "2026-04-15 maintenance", "123-456", "true story", "null check", "" }) {
            PushMessage msg = new PushMessage("custom", plain, 1);
            JsonNode root = MAPPER.readTree(PushSenderMqtt.buildMqttPayload(msg));
            assertEquals("custom", root.get("messageType").asText());
            assertTrue(root.get("payload").isTextual(), "Expected string node for payload: " + plain);
            assertEquals(plain, root.get("payload").asText());
        }
    }
}
