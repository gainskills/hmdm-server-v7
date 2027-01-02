# Mosquitto broker for Headwind

## Why
Headwind's built-in MQTT broker keeps waiting messages in memory only. If the server restarts while a device is offline, push commands for that device (reboot, lock, etc.) are lost. Mosquitto saves them to disk and delivers them when the device reconnects.

Settings changes don't need this: they are stored in the database and the launcher fetches them on reconnect.

## Setup
Run these from the folder that holds Headwind's `docker-compose` file, after copying `config/` there as `mqtt/config/`.

**1. Create the logins.** Use a new strong password for `admin`. For `hmdm`,
use the uppercase SHA-1 digest of `hmdm` followed by your existing `hash.secret`
(`SHARED_SECRET`). Compute it in a private terminal and treat the output as a
password. Use the interactive prompts to keep both credentials out of shell
history and process arguments.

```bash
read -rs -p "Headwind shared secret: " shared_secret
printf '\n'
printf 'hmdm%s' "$shared_secret" | sha1sum | cut -d' ' -f1 | tr a-f A-F
unset shared_secret

mkdir -p mqtt/data
docker run --rm -it -v ./mqtt:/mosquitto eclipse-mosquitto:2 sh -ec '
    umask 077
    touch /mosquitto/config/passwd
    mosquitto_passwd /mosquitto/config/passwd hmdm
    mosquitto_passwd /mosquitto/config/passwd admin
    chmod 0600 /mosquitto/config/passwd /mosquitto/config/acl
    chown -R mosquitto:mosquitto /mosquitto/config /mosquitto/data
'
```

**2. Add the service to docker-compose** and move port 31000 from `hmdm` to Mosquitto (the default device port is 31000):

```yaml
  mosquitto:
    image: eclipse-mosquitto:2
    ports:
      - 31000:1883
    volumes:
      - ./mqtt/config:/mosquitto/config
      - ./mqtt/data:/mosquitto/data
```
In the `hmdm` service: remove `31000:31000` from `ports` and add `mosquitto` under `depends_on`.
`mqtt/data` must be on permanent storage, otherwise saved messages are lost anyway.

Mosquitto writes queued messages to disk every 10 seconds (`autosave_interval`) and on a normal shutdown. If it crashes, messages received since the last save are lost.
Sessions of devices that stay offline longer than 30 days (`persistent_client_expiration`) are removed together with their queued messages.

The bundled config sets `max_keepalive 900`, a 15-minute cap on the MQTT
keepalive. Mosquitto rejects MQTT 3.1.1 clients that advertise more than
900 seconds. A client advertising 900 seconds has a nominal idle timeout
of 22 minutes 30 seconds.

**3. Point Headwind at Mosquitto.** In Headwind's `ROOT.xml`, set these parameters (edit the existing lines, do not add duplicates):
```xml
<Parameter name="mqtt.server.uri" value="mosquitto:1883"/>
<Parameter name="mqtt.external" value="1"/>
<Parameter name="mqtt.admin.password" value="REPLACE_WITH_ADMIN_PASSWORD"/>
```
Replace the password placeholder and keep `mqtt.auth` set to `1`. The shared
`hmdm` credential and `%c` ACL bind subscriptions to the supplied client ID, not
to a separately authenticated device. Restrict ingress and use a TLS listener
for device traffic over untrusted networks; TLS alone does not establish device
ownership of an ID. Do not treat the plain-TCP forwarding example as production
transport hardening.

The server publisher connects to `mosquitto:1883` over the Compose network.
A bare host and port stay server-side. Android devices using the default endpoint
connect to the public MDM host on port 31000, which Docker forwards to Mosquitto
on port 1883. Devices do not need to resolve the Docker service name.

For a separate public endpoint, set `mqtt.device.uri` explicitly, for example
`ssl://mqtt.example.org:8883`. Configure a reachable TLS listener with a trusted
certificate first. If you use a full internal URI like `tcp://mosquitto:1883`
for `mqtt.server.uri`, also set `mqtt.device.uri` or the internal URI will be
advertised to devices.

With `mqtt.message.delay` above zero, Headwind queues up to 10,000 waiting
commands in memory. A full queue drops new MQTT commands and logs a warning
at most once every 30 seconds. Broker persistence only covers messages that
reach Mosquitto. The HTTP polling path remains separate.

## Check
- Headwind log: `MQTT service not started, use external MQTT server tcp://mosquitto:1883`
- Mosquitto logs warnings and errors to stdout. Temporarily add `log_type notice`
  to `mosquitto.conf` and restart the broker if you need connection logs for
  `HMDMServer` (user `admin`) and devices (user `hmdm`).

## Test
1. Put a device in airplane mode.
2. In the panel, send a `reboot` push to it.
3. `docker compose down`, then `docker compose up -d`.
4. Turn airplane mode off: the device reboots within seconds.
