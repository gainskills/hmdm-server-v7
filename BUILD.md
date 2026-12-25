# Building the Headwind MDM Web Console 

This instruction has been tested on Ubuntu Linux 24.04 LTS.

You need a server or virtual machine having at least 4Gb RAM (8Gb recommended).

## Upgrading an existing installation

This release changes how the server derives its JWT signing key. When upgrading from
a version that used the previous key format, existing sessions (including Remember Me)
expire even if you keep the same `jwt.secretkey`. Ask users to sign in again and
renew JWTs used by API integrations. Upgrade all nodes together to avoid intermittent
authentication failures while nodes use different key formats.

If you use an external MQTT broker with authentication, set `mqtt.admin.password`
to the broker credential before upgrading. A missing or blank password now stops
startup. The embedded broker generates a private password shared with its publisher
at startup when no password is configured.

For Let's Encrypt renewals, keep Python 3 installed so the renewal script can inspect
the active connector in Tomcat's `conf/server.xml`. Both Tomcat 10.1+/11 HTTPS and
embedded MQTT TLS use native PEM files installed atomically in `$TOMCAT_HOME/ssl/`
(`<domain>.key.pem` at `0640` and `<domain>.fullchain.pem` at `0644`), referenced by
`certificateKeyFile` and `certificateFile` without `keytool` or JKS keystores.
If an existing connector still uses a legacy `.jks` keystore, the renewal script prints
a warning so you can switch it to native PEM.

### External MQTT plugins

Rebuild external plugins that construct `MqttEnvelope` with a Paho message or
call `MqttThrottledSender.setClient(MqttClient)` before deploying this release.
The old Paho signatures are binary-incompatible with the HiveMQ implementation.
Use `new MqttEnvelope(address, payloadBytes, mqttQos)` with HiveMQ's `MqttQos`
and pass a HiveMQ `Mqtt3BlockingClient` to `setClient`. Plugins using only the
unchanged `PushService` API need no changes for this migration.

## Build instructions

### 1. Install required software

    sudo apt update
    sudo apt install -y tomcat10 maven postgresql certbot python3

### 2. Create the PostgreSQL database and user

    sudo su - postgres
    psql
    postgres=# CREATE USER hmdm WITH PASSWORD 'topsecret';
    postgres=# CREATE DATABASE hmdm WITH OWNER=hmdm;
    postgres=# \q
    exit

*If you get "Connection refused" error, fix the Tomcat installation issues.*

### 3. Clone the repository

    git clone https://github.com/h-mdm/hmdm-server-v7
    cd hmdm-server-v7

### 4. Create the properties file from the sample

    cp server/build.properties.example server/build.properties
    cp plugins/audit/build.properties.example plugins/audit/build.properties

Update the contents of the server/build.properties file.

### 5. Build the source code

    mvn install

Note: this command takes a long time because of the front-end build.
Subsequent builds will be much faster if only back-end is changed.

For front-end development, use the workflow explained in the 
FRONTEND_DEV_GUIDE.md (section 4 "Getting Started"). In short:
 - Use pnpm command-line tools and Visual Studio Code for debugging.
 - Once the debugging is done, use Maven for building the production release.

To avoid including debug info in the production release, use the command 
(in the plugin or server directory):

    mvn clean -Pfrontend

### 6. Deploy the built artifact 

Notice: ***To deploy Headwind MDM, you need a static IP address and a domain name.** 
We do not recommend running the deployment script on a laptop or developer's
computer using `127.0.0.1`. For development purposes, deploy the software
on an Internet-based host, then dump the database and copy it to the 
developer machine.*

Run the installer script (as root)

    sudo ./hmdm_install.sh

This script will deploy the compiled WAR file, configure the web application,
and install the HTTPS certificate using Let's Encrypt.

### 7. You're all set!

On success, the installer script provides you with the URL. Open 
Headwind MDM in browser (use `admin:admin` for the first sign-in and 
change the password to a stronger one).


### Runtime requirements and shared libraries

This build targets **Java 21** and **Tomcat 10.1+ / Tomcat 11** (Jakarta Servlet 6.0 / Jakarta EE 10,
preferring current production releases such as `tomcat:10.1-jdk21-temurin-noble` or Tomcat 11).

Deploy the matching `target/shared-libs` with the WAR and remove obsolete
ActiveMQ Classic, Eclipse Paho, reload4j, `slf4j-log4j12`, and `jjwt-0.9.1.jar`
from Tomcat's shared classpath. Keep the matching `jjwt-api`, `jjwt-impl`, and
`jjwt-jackson` JARs supplied with the release. Logging uses SLF4J 2.0 + Logback (`logback.config`, falling back
to the bundled `logback.xml`). Restart Tomcat after changing libraries or context settings.

Before changing Tomcat, the installer checks both the release libraries and Tomcat's
`lib` directory for obsolete dependencies and conflicting numeric versions of the
same Maven artifact. It lists the conflicting paths and exits without deleting any
JARs. Rebuild from a clean target if the release contains old versions. Check other
applications sharing Tomcat before moving an installed JAR. To run the check alone,
use `bash install/check-shared-libs.sh target/shared-libs "$TOMCAT_HOME/lib"`.

### Plugin index maintenance

At startup, Liquibase checks nine indexes across the audit, deviceinfo, devicelog, messaging and push plugins. It recreates missing indexes concurrently, including indexes dropped manually. Plan for the extra database load on the next restart after a drop.

### MQTT, TLS, and update statistics settings

Set these parameters in the application's Tomcat context (`install/context_template.xml`).
For a Maven-filtered `server/conf/context.xml`, the same keys are declared in
`server/build.properties.example`.

| Setting | Behavior |
| --- | --- |
| `mqtt.server.uri` | A legacy `host:port` address (such as `localhost:31000`) stays server-only. A full URI (`tcp://`, `mqtt://`, `ssl://`, or `mqtts://`) is normalized to `tcp://` or `ssl://` and also returned as `mqttUrl` during device sync unless `mqtt.device.uri` overrides it. An empty value disables broker startup. |
| `mqtt.device.uri` | Optional public URL returned to Android devices when their reachable address differs from the server publisher's address (for example `tcp://mosquitto:1883` internally with `ssl://mqtt.example.org:8883` externally). |
| `mqtt.external` | Use `1` / `true` for an external broker (ActiveMQ Artemis or Mosquitto). Use `0` / `false` to run the embedded ActiveMQ Artemis broker. |
| `mqtt.bind.host` | Optional bind interface for the embedded broker (for example `0.0.0.0`). When omitted, the embedded broker binds to the host in `mqtt.server.uri`. |
| `mqtt.admin.password` | Admin password used by the HiveMQ publisher when `mqtt.auth=true`. Match the external broker's admin account when `mqtt.external=1`. |
| `mqtt.ca.path` | Optional PEM CA certificate file trusted by the server's HiveMQ publisher (scoped to the publisher; useful for private CAs without modifying the JVM truststore). |
| `ssl.pem.key.path` | Path to the PEM private key file for embedded Artemis TLS (`ssl://` / `mqtts://`). |
| `ssl.pem.cert.path` | Path to the PEM certificate chain file for embedded Artemis TLS. |
| `ssl.pem.config.path` | Optional path for the generated Artemis `PEMCFG` file. Defaults to `$CATALINA_BASE/temp/hmdm-mqtt-<port>.pemcfg`. |
| `send.stats` | Controls whether the server may submit anonymous usage statistics from the Updates page. Enabled (`true`) by default in this public repository; set to `false` (or `0`) to enforce opt-out on the server and disable the checkbox in the UI. |

#### MQTT domain configuration notes

The server skips new incoming commands while its publisher is disconnected from the broker,
and pauses draining any already-queued throttled commands until the publisher reconnects.
After an initial connection failure, embedded TCP and external publishers retry
every 30 seconds. With throttling enabled, the publisher queues up to 10,000
commands. At capacity it drops incoming commands and logs at most one warning
every 30 seconds.
If a publish fails after transmission, the device may already have received the
command. The server logs the uncertain delivery and avoids publishing it again.
Check device state before resending. Broker queues for offline devices apply only
after the broker accepts a message.

- **URL normalization:** `tcp` / `mqtt` default to port `1883`, and `ssl` / `mqtts` default to port `8883`. Devices always receive the normalized `tcp://` or `ssl://` URI. Keep credentials out of `mqtt.server.uri` and `mqtt.device.uri`.
- **Single-domain topology:** Set `mqtt.server.uri=ssl://mqtt.example.org:8883` and leave `mqtt.device.uri` empty. Both the server publisher and Android devices target `mqtt.example.org:8883` (matching the TLS certificate SAN).
- **Split internal/public topology:** Point `mqtt.server.uri` at the internal broker hostname (for example `tcp://mosquitto:1883`) and set `mqtt.device.uri=ssl://mqtt.example.org:8883` for Android devices. Note that setting `mqtt.device.uri` alone does not enable TLS on the broker.
- **Embedded TLS & PEM automatic reload:** With `mqtt.external=0` and an `ssl://` URI, provide readable `ssl.pem.key.path` and `ssl.pem.cert.path` files. Embedded Artemis loads them via `PEMCFG` with `sslAutoReload=true`, so renewed PEM files (such as Let's Encrypt renewals) reload automatically without restarting Tomcat. Startup fails closed if PEM files are missing or unreadable, or if the embedded publisher cannot complete verified TLS to the broker; no plaintext fallback is attempted.
- **Docker routing & embedded hostname verification (pending):** If the embedded broker listens on `mqtt.bind.host=0.0.0.0` while `mqtt.server.uri` uses a public domain, the publisher still resolves and connects to the hostname in `mqtt.server.uri` with full TLS hostname verification enabled. Automated Docker `extra_hosts` wiring and loopback-socket connection with original TLS SNI/hostname verification remain pending as agreed.
- **Embedded vs. external Mosquitto (`install/mosquitto/`):** The embedded ActiveMQ Artemis broker keeps queued messages in memory only (`persistenceEnabled=false`). If Tomcat restarts while a device is offline, pending push commands (`reboot`, `lock`, etc.) are lost (configuration and settings changes are unaffected because they are stored in PostgreSQL and fetched by the launcher on reconnect). To persist offline push commands across restarts, run an external Mosquitto broker as documented in `install/mosquitto/README.md` (`mqtt.external=1`, `mqtt.server.uri=mosquitto:1883`, plus `mqtt.admin.password`). `PushSenderMqtt` publishes with QoS 2 (`EXACTLY_ONCE`), which Mosquitto writes to disk for persistent device sessions. Pair `mqtt.server.uri=mosquitto:1883` with an optional `mqtt.device.uri=ssl://mqtt.example.org:8883` if devices connect over TLS or a separate public hostname.
- **External brokers:** Require no local server key (`ssl.pem.*` is unused). The HiveMQ publisher validates the broker certificate against the JVM truststore (or `mqtt.ca.path` when set), and Android devices validate the certificate independently.

#### Update statistics capability (`send.stats`)

Update statistics reporting is **enabled by default** (`send.stats=true`). To disable it for an installation, set `<Parameter name="send.stats" value="false"/>` in the Tomcat context XML (or `send.stats=false` in `server/build.properties`). When disabled, the backend ignores `sendStats=true` in update requests and the Updates page renders the checkbox unchecked and disabled.

#### Installer environment variables

`hmdm_install.sh` installs `logback-hmdm.xml` (30-day rotation for application and audit logs) and accepts `MQTT_SERVER_URI`, `MQTT_DEVICE_URI`, `MQTT_EXTERNAL`, `MQTT_BIND_HOST`, `MQTT_ADMIN_PASSWORD`, `MQTT_CA_PATH`, `SSL_PEM_KEY_PATH`, `SSL_PEM_CERT_PATH`, and `SSL_PEM_CONFIG_PATH`. With no overrides it defaults `MQTT_SERVER_URI` to `$BASE_DOMAIN:31000` (legacy server-only) and generates a random embedded broker password. For an external broker, provide `MQTT_ADMIN_PASSWORD`. For embedded TLS, provision readable PEM files before running the installer and pass `SSL_PEM_KEY_PATH` and `SSL_PEM_CERT_PATH`. Keep `SSL_PEM_CONFIG_PATH` separate from both inputs. Before the database reset prompt, the installer checks any nonempty MQTT endpoint overrides using `install/check-mqtt-uri.py` (Python 3.8+ required for overrides), validates the admin password, and checks embedded TLS file access as the Tomcat user.


## Regression checks

Set `HMDM_TEST_PG_URL` to a PostgreSQL JDBC URL for a test database before running
`mvn package -Dsurefire.timeout=120` to include the device group, Device Log and
push schedule mapper tests. These tests use session-local temporary tables.
Run `bash tests/https-renewal.sh` with OpenSSL and Python 3 to exercise native PEM
certificate installation, connector detection, and renewal without changing firewall
rules or restarting Tomcat.
