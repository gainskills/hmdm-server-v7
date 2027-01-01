# Device command delivery

## Embedded Artemis vs external Mosquitto (`NotificationMqttTaskModule`, `PushSenderMqtt`, `install/mosquitto/README.md`)

- Embedded ActiveMQ Artemis keeps queued push messages **in memory only** (commands for offline devices are lost on server restart). External Mosquitto (`install/mosquitto/README.md`, `install/mosquitto/config/{mosquitto.conf,acl}`) persists queued commands to disk (`persistence true`, `autosave_interval`, `persistent_client_expiration`) so offline devices receive them on reconnect.
- Keep compatibility with the external Mosquitto deployment contract with `mqtt.external=1`, `mqtt.auth=1`, `mqtt.server.uri` pointing to the broker (e.g., `mosquitto:1883`), optional `mqtt.device.uri` for device-facing endpoints (port `31000` or TLS `ssl://...:8883`), server login `admin` with `mqtt.admin.password` (`topic readwrite #`), and device login `hmdm` with uppercase `SHA1("hmdm" + hash.secret)` using device ID as client ID (`pattern read %c`).
- Enforce per-client-ID topic isolation for `MQTT_USERNAME` (`hmdm`) in embedded Artemis `ActiveMQSecurityManager3.validateUserAndRole` (matching Mosquitto's `pattern read %c` and rejecting `#`/`+` wildcards) so devices cannot sniff other devices' commands.
- External mode (`mqtt.external=1`/`true`) fails closed on missing/blank/placeholder `mqtt.admin.password` (using `StringUtil.isUnresolvedPlaceholder`). Resolve `mqtt.message.delay` and `polling.timeout` with `StringUtil.resolveParameter` and clamp `polling.timeout >= 1`.
- Embedded mode generates a per-injector `SecureRandom` admin password when unconfigured and shares it with `PushSenderMqtt`.
- Embedded TLS PEM config writes atomically with `Files.isSameFile` overwrite protection so `ssl.pem.config.path` can never overwrite key or cert files; share the same Tomcat-readable PEM files provisioned for Tomcat HTTPS (`$TOMCAT_HOME/ssl/`).
- Do not retry QoS 2 publishes after uncertain delivery (avoids duplicate device commands). Pause draining in `MqttThrottledSender.run()` while disconnected instead of discarding queued commands, disconnect `mqttClient` if startup handoff throws, and rate-limit overflow and disconnect warnings.
- Never wrap fleet-wide MQTT push loops (`PushService.notifyDevicesOnUpdate`) in `@Transactional`, and resolve device identifiers in batch rather than N+1 `getDeviceById` queries.
- Keep `NotificationResource` signature URL-decoding (`+` → `%2B`, catching malformed `%` escapes) and payload logging consistent with `LongPollingServlet`.

### `PushSenderMqtt` JSON envelopes

Build MQTT JSON envelopes with Jackson `JsonMapper` configured with `DeserializationFeature.FAIL_ON_TRAILING_TOKENS`. If `readTree(payload)` fails or returns `MissingNode` (e.g., `""` or plain text starting with a number/boolean like `"2026-04-15 maintenance"`), serialize `payload` as a JSON string so no payload is truncated and no keys can be injected.

## Long-polling (`PushSenderPolling`, `LongPollingServlet`)

One poll claims the full ordered backlog. Only delivery updates are batched. [Measure response size as well as SQL counts](../../../../BUILD.md#regression-checks) before changing delivery limits. A successful dispatch does not confirm device execution; never automatically replay partially accepted sends.

- Keep `deviceIdMap` and `deviceContextMap` as `ConcurrentHashMap`s, guard `AsyncContext.complete()` with an `AtomicBoolean`, supersede stale contexts cleanly on reconnect, use `remove(deviceId, entry)`, and re-queue undelivered messages on `onError`.

- A disconnect can happen while the database marks messages delivered. Claim the current entry after the read, drain it once on completion or error, and persist unclaimed messages. Test timeout, reconnect and disconnect during a read with `PushSenderPollingTest`.

- Serialize backlog reads through transfer with live sends and the servlet's
  initial drain using bounded lock storage. Do not hold context/message locks
  during the database read; timeout and disconnect must still complete. Cover
  older backlog versus newer live sends, replacement polls and at-most-once
  completion. Preserve public legacy methods for external callers.

## Alert WebSocket handoff

Publish callback continuation and transfer drain ownership atomically, including
synchronous `sendText` callbacks. Keep stack-safe synchronous draining, per-session
serialization and the 64-message pending bound. `AlertWebsocketHandoffTest` covers
the callback/return boundary; a queued alert must not lose its sender owner.

## Bulk dispatch

Use PushService.dispatch for interactive messaging and push scopes. Invalid group or configuration IDs must never fall back to the fleet. Continue other targets after individual persistence failures, report the failed batch and avoid automatic replay. Server acceptance does not guarantee device acknowledgement.
