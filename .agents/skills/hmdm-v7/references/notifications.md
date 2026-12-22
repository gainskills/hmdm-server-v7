# Device command delivery

## Embedded Artemis vs external Mosquitto (`NotificationMqttTaskModule`, `PushSenderMqtt`, `install/mosquitto/README.md`)

- Embedded ActiveMQ Artemis keeps queued push messages **in memory only** (commands for offline devices are lost on server restart). External Mosquitto (`install/mosquitto/README.md`, `install/mosquitto/config/{mosquitto.conf,acl}`) persists queued commands to disk (`persistence true`, `autosave_interval`, `persistent_client_expiration`) so offline devices receive them on reconnect.
- Keep compatibility with the external Mosquitto deployment contract with `mqtt.external=1`, `mqtt.auth=1`, `mqtt.server.uri` pointing to the broker (e.g., `mosquitto:1883`), optional `mqtt.device.uri` for device-facing endpoints (port `31000` or TLS `ssl://...:8883`), server login `admin` with `mqtt.admin.password` (`topic readwrite #`), and device login `hmdm` with uppercase `SHA1("hmdm" + hash.secret)` using device ID as client ID (`pattern read %c`).
- External mode (`mqtt.external=1`/`true`) fails closed on missing/blank/placeholder `mqtt.admin.password`.
- Embedded mode generates a per-injector `SecureRandom` admin password when unconfigured and shares it with `PushSenderMqtt`.
- Embedded TLS PEM config writes atomically with `Files.isSameFile` overwrite protection so `ssl.pem.config.path` can never overwrite key or cert files.
- Do not retry QoS 2 publishes after uncertain delivery (avoids duplicate device commands). Rate-limit overflow and disconnect warnings.

### `PushSenderMqtt` JSON envelopes

Build MQTT JSON envelopes with Jackson `JsonMapper` configured with `DeserializationFeature.FAIL_ON_TRAILING_TOKENS`. If `readTree(payload)` fails or returns `MissingNode` (e.g., `""` or plain text starting with a number/boolean like `"2026-04-15 maintenance"`), serialize `payload` as a JSON string so no payload is truncated and no keys can be injected.

## Long-polling (`PushSenderPolling`, `LongPollingServlet`)

- Keep `deviceIdMap` and `deviceContextMap` as `ConcurrentHashMap`s, guard `AsyncContext.complete()` with an `AtomicBoolean`, supersede stale contexts cleanly on reconnect, use `remove(deviceId, entry)`, and re-queue undelivered messages on `onError`.

- A disconnect can happen while the database marks messages delivered. Claim the current entry after the read, drain it once on completion or error, and persist unclaimed messages. Test timeout, reconnect and disconnect during a read with `PushSenderPollingTest`.
