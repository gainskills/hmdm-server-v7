# Building the Headwind MDM Web Console 

This instruction has been tested on Ubuntu Linux 24.04 LTS.

You need a server or virtual machine having at least 4Gb RAM (8Gb recommended).

## Upgrading an existing installation

This release changes how the server derives its JWT signing key. When upgrading from
a version that used the previous key format, existing JWTs (including Remember Me
tokens) become invalid even if you keep the same `jwt.secretkey`. Renew JWTs used
by API integrations. This key change alone does not invalidate database or native
Tomcat browser sessions. Upgrade all nodes together to avoid intermittent
authentication failures while nodes use different key formats.

If you use an external MQTT broker with authentication, set `mqtt.admin.password`
to the broker credential before upgrading. A missing or blank password now stops
startup. The embedded broker generates a private password shared with its publisher
at startup when no password is configured. Before stopping Tomcat 9, `migrate.sh`
checks MQTT endpoints, the external broker mode, the required admin password and
Tomcat read access to configured TLS inputs. Correct any errors in the original
context XML and rerun migration. For embedded TLS, keep the generated
`ssl.pem.config.path` separate from both PEM inputs, including symlinks and hard links.

### Updating the web application

Back up PostgreSQL before updating. For releases with shared dependency changes,
check and synchronize Tomcat's shared libraries using the matching release first.
A WAR update alone cannot upgrade those dependencies. This build provides
`org.json:json:20261213` in the shared libraries. Replace the previous JSON JAR
while Tomcat is stopped and check every standalone plugin on that host.

The installed `update-web-app.sh` needs Python 3. It validates the staged archive
and web descriptor, then saves the current WAR under `$TOMCAT_HOME/<name>.war.bak.<suffix>`.
Keep the printed backup path. A successful update requires a fresh `OK` signal
within 120 seconds. The generated updater knows the installation's signal path.
If running the source script directly, set `INSTALL_FLAG_FILE` to the context's
`initialization.completion.signal.file` when it differs from `$TOMCAT_HOME/work/hmdm_install_flag`.

If startup fails, the updater stops Tomcat and keeps the download and manifest.
Check the logs and the status of Liquibase migrations before recovery. With Tomcat
stopped, restore the matching database and shared libraries if needed, then copy
the saved WAR back to its original name in `webapps/` with mode `0644`. Restart
Tomcat and verify the application before removing old backups.

### Device identity

A current device number takes precedence. If a fallback identifier such as an old
number, IMEI or serial matches multiple devices, sync rejects the lookup without
creating a device. Resolve duplicate records before retrying. Polling also rejects
ambiguous old numbers without marking messages delivered.

### Roles and command delivery

- Grant `plugin_push_send` to users who create or edit scheduled commands.
  Deleting a schedule requires `plugin_push_delete`. Review roles that previously
  used history deletion permission to schedule commands.
  Scheduled tasks use the Tomcat JVM's time zone. Check the startup log for
  `Starting Push schedule task runner` and compare the server time in
  `Saved scheduled push` with the intended run time. The five fields accept
  a number, `*` or `*/n`. Sunday is 1. Missed minutes are not replayed.
  A matching task logs `Processing scheduled message` with its ID. Push
  history records each targeted device before delivery and does not confirm
  that the device executed the command.
- For `POST /rest/private/devices/search` and interactive Audit, Device Info,
  Device Log, Messaging, Push history and Push schedule searches, use a `pageSize`
  of 1 through 1,000 and a one-based `pageNum`. Invalid pages and offsets above
  2,147,483,647 return a validation error. Use multiple pages or an available
  export for larger results. Fleet notifications use separate, ID-ordered batches
  of 500. Failure to resolve a scheduled target leaves other schedules running.
- Messaging requires a positive ID for group and configuration targets.
  Use the explicit `all` scope for a broadcast to accessible devices.
- Device Log checks the stored rule and the replacement before saving. Users
  need access to every explicit device and group. Configuration-wide and global
  rules require full device access. The same scope checks apply to deletion.
- When a request carries both a verified bearer token and a browser session,
  the audit record follows the bearer identity. Plugin access changes are
  recorded under `POST /rest/private/plugin/main/disabled` when audit is enabled.

For Let's Encrypt renewals, keep Python 3 installed so the renewal script can inspect
the active connector in Tomcat's `conf/server.xml`. Both Tomcat 11 HTTPS and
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
existing `PushService` methods need no changes for this migration.

The `NotificationDAO.getPendingMessagesForDelivery(String)` overload has been
removed. External plugins using it must resolve a unique device and pass the
integer ID. The mapper's number lookup remains available. User-scoped push
iteration requires an authenticated user. Scheduled tasks use customer-scoped
targets.

Deploy the core and standalone plugin WARs from the same build. Push, Messaging,
Device Info and Device Log use the core application's MQTT connection and throttle
queue. See [standalone plugin deployment](plugin-dev/README.md#deploying-the-plugin)
for Tomcat context settings and a delivery check.

## Build instructions

### 1. Install required software

    sudo apt update
    sudo apt install -y openjdk-25-jdk-headless maven postgresql certbot python3

JDK 25 is the minimum for builds and deployment. Use Maven 3.10.x when
verifying build-tool changes; JDK 27 is also a build compatibility target.
Check `mvn -version` to confirm which JDK Maven is using. If the distribution
packages an older Maven, install [Maven 3.10.x](https://maven.apache.org/download.cgi)
separately for those checks. The reactor compiles with `--release 25`
on newer JDKs.

Install a current [Tomcat 11.0.x release](https://tomcat.apache.org/download-11.cgi).
The installer can install `tomcat11` when available from apt. Otherwise install
Apache Tomcat 11 and configure its systemd service before running the installer.
For a distribution archive under `/var/lib/tomcat11`, use `tomcat11.service`
as a template and set its `JAVA_HOME` to the installed JDK. The Tomcat 9 migration downloads
Tomcat 11 and installs `tomcat11.service` with an explicit `JAVA_HOME`. See the
[migration instructions](install/README.md#ubuntu-2404-or-later) if your package
repository does not supply Java 25.

On each host, compare the running version in the latest startup log with the
Apache release or distribution security updates. Headwind uses HTTP(S). Keep
[AJP](https://tomcat.apache.org/tomcat-11.0-doc/security-howto.html) disabled.
For the supplied service these commands show the installed version and check
active connector definitions without printing secrets. Adjust the base path for
other installations and inspect any protocol substitutions manually.

```bash
CATALINA_BASE=/var/lib/tomcat11
sudo "$CATALINA_BASE/bin/version.sh"
sudo python3 -I - "$CATALINA_BASE/conf/server.xml" <<'CHECK'
import sys
import xml.etree.ElementTree as ET
for connector in ET.parse(sys.argv[1]).iter("Connector"):
    protocol = connector.get("protocol", "")
    if "ajp" in protocol.lower() or "$" in protocol:
        sys.exit("Check active connector protocol before deployment")
print("No active AJP connector in server.xml")
CHECK
```

### 2. Create the PostgreSQL database and user

    sudo su - postgres
    psql
    postgres=# CREATE USER hmdm WITH PASSWORD 'topsecret';
    postgres=# CREATE DATABASE hmdm WITH OWNER=hmdm;
    postgres=# \q
    exit

*If you get "Connection refused" error, fix the PostgreSQL installation issues.*

### 3. Clone the repository

    git clone https://github.com/h-mdm/hmdm-server-v7
    cd hmdm-server-v7

### 4. Create the properties file from the sample

    cp server/build.properties.example server/build.properties
    cp plugins/audit/build.properties.example plugins/audit/build.properties

Update the contents of the server/build.properties file.

For local Windows development, update the sample's Tomcat and repository paths
to match your checkout. If you use `deploy-dev.bat`, keep `base.url` at the
Tomcat server's root URL and set the actual local database credentials.

### 5. Build the source code

Build from the repository root so Maven builds the Angular 22 UI kit before
the plugins. Maven installs Node 24.20.0 and pnpm 10.33.0. If you build a plugin
separately, [build the UI kit first](#frontend-development).
Rebuild external web plugins with the Angular 22 and Native Federation versions
in the simple plugin template. Deploy the shell and remotes together.

    mvn install

Run one Maven build per checkout. Concurrent builds can remove each other's
Node installation files under `target/node/tmp`. Use separate worktrees for
parallel builds. If Node installation fails there, let other builds finish
and retry the clean build below.

For a clean build, run the following from the repository root. This removes
previously packaged bundles and rebuilds the UI kit before its consumers.

    mvn clean package -Pfrontend

Incremental builds compare each module's `target/frontend.built` timestamp with
the project sources, workspace manifests, lockfile, Angular and TypeScript
configuration, Maven configuration and built UI kit. Missing entry files also
force a rebuild, including either `index.html` or `remoteEntry.json` for the
core. Use a clean build after deleting or renaming inputs,
restoring cached outputs, or switching branches. Timestamp checks cannot
detect every removal or a restored file with an older modification time.

#### Frontend development

Start PostgreSQL and deploy the backend first. The [development environment](server/src/main/web/projects/core/src/environments/environment.development.ts)
uses `http://localhost:8080/`. Adjust `baseApiUrl` for another context and
restart the shell. Use the Node and pnpm versions from the root POM.
In separate terminals, each starting at the repository root:

```bash
# Shell
cd server/src/main/web
pnpm install --frozen-lockfile
pnpm exec ng build hmdm-ui-kit
pnpm run start
```

```bash
# Optional remote, using Audit as an example
cd plugins/audit/src/main/web
pnpm install --frozen-lockfile
pnpm run start
```

Open the shell on `http://localhost:4200/`. Ports: audit 4201, messaging 4202,
devicelog 4203, deviceinfo 4204, push 4205 and xtra 4216. For UI kit edits run
`pnpm exec ng build hmdm-ui-kit --watch` in the shell workspace. If a remote
fails, check its `remoteEntry.json` in the browser network panel, the configured
origin, backend URL and shared dependency versions. Keep browser security enabled.
Restart after federation config changes; `pnpm run start:clean` resets shell caches.

#### Release archive

After step 4, run `./release.sh` from the repository root with Bash and Python 3.8+.
The script selects a JDK 25 or later using `JAVA_HOME`, the JDK behind `java`
on `PATH`, then macOS (Homebrew or `java_home`) or Linux (`/usr/lib/jvm`)
discovery. For a JDK installed elsewhere, set `JAVA_HOME` explicitly.
It runs `mvn clean install -Pfrontend`, validates the WAR and shared libraries,
and writes `target/hmdm-<server-version>.zip` and `target/hmdm-<server-version>.zip.sha256`. Ordinary `mvn install` still
produces `server/target/launcher.war` and `target/shared-libs/` separately.
The archive includes [deployment instructions](install/README.md), template
files and installer utilities. Keep local settings in `server/build.properties`;
the generated Tomcat context is private and excluded from the ZIP.

### 6. Deploy the built artifact 

Notice: ***To deploy Headwind MDM, you need a static IP address and a domain name.** 
We do not recommend running the deployment script on a laptop or developer's
computer using `127.0.0.1`. For development purposes, deploy the software
on an Internet-based host, then dump the database and copy it to the 
developer machine.*

Configure and start the Tomcat systemd service with Java 25 or later, then run
the installer script (as root):

    sudo ./hmdm_install.sh

This script will deploy the compiled WAR file, configure the web application,
and install the HTTPS certificate using Let's Encrypt.

For Windows development, build with Maven, stop a dedicated local Tomcat
instance, and run `deploy-dev.bat` from Command Prompt with `CATALINA_HOME` set.
The helper deploys at `/` using `CATALINA_BASE` (or `CATALINA_HOME` if unset). It
keeps any existing `ROOT.xml` and copies missing shared JARs. If you changed the
build properties, update the existing context yourself. Before redeploying with
changed dependencies, move obsolete Headwind JARs out of both Tomcat library
directories. Start Tomcat and open the URL configured in `base.url`.

### 7. You're all set!

On success, the installer script provides you with the URL. Open 
Headwind MDM in browser (use `admin:admin` for the first sign-in and 
change the password to a stronger one).


### Runtime requirements and shared libraries

This build requires **Java 25 or later** and **Tomcat 11**
(Jakarta Servlet 6.1 and WebSocket 2.2).
Before deploying the WAR, configure the Tomcat service to use Java 25 and
check the JVM version in its startup log. Apply this to standalone plugin
hosts as well. A WAR-only update cannot install a new JVM or shared libraries.

Tomcat 11 can run connector tasks on virtual threads with
[`useVirtualThreads="true"`](https://tomcat.apache.org/tomcat-11.0-doc/config/http.html#Standard_Implementation)
on a connector that uses its internal executor. Java 25 includes
[JEP 491](https://openjdk.org/jeps/491), which removes monitor-related virtual
thread pinning. Leave the executor unchanged by default: switching removes the
platform pool's `maxThreads` limit. Before enabling it in production, compare
request latency, PostgreSQL connection waits, and overload behavior under a
representative workload. Keep background queue limits and async long polling.

Deploy the matching `target/shared-libs` with the WAR and remove obsolete
ActiveMQ Classic, Eclipse Paho, reload4j, `slf4j-log4j12`, and `jjwt-0.9.1.jar`
from Tomcat's shared classpath. Keep the matching `jjwt-api`, `jjwt-impl`, and
`jjwt-jackson` JARs supplied with the release. Logging uses SLF4J 2.0 + Logback (`logback.config`, falling back
to the bundled `logback.xml`). Restart Tomcat after changing libraries or context settings.

Keep both `commons-collections-3.2.2.jar` and `commons-collections4-4.5.0.jar` from
this release. Artemis and BeanUtils use the older package namespace. For Docker,
rebuild the image with the matching `lib/` and WAR and check for mounts hiding
the image's libraries. `release.sh` tests Artemis against the staged libraries
using the JDK selected for Maven. To run the check separately, set `JAVA_HOME`
to the build JDK and run:

```bash
"${JAVA_HOME:+$JAVA_HOME/bin/}java" -cp 'target/shared-libs/*' tests/SharedLibraries.java
```

Before changing Tomcat, the installer checks both the release libraries and Tomcat's
`lib` directory for obsolete dependencies and conflicting numeric versions of the
same Maven artifact. It lists the conflicting paths and exits without deleting any
JARs. Rebuild from a clean target if the release contains old versions. Check other
applications sharing Tomcat before moving an installed JAR. To run the check alone,
use `bash install/check-shared-libs.sh target/shared-libs "$TOMCAT_HOME/lib"`.

### PostgreSQL index maintenance

At startup, Liquibase checks nine core indexes, three notification indexes and
nine indexes across the built-in plugins. Missing indexes are created concurrently,
including indexes dropped manually. Plan for the extra database load on the next
restart after a drop. A warning about an unexpected index definition means the
existing valid index was left in place. Compare its table, columns, ordering and
predicate with the corresponding changelog before deciding whether to replace it.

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

Surefire writes test stdout and stderr, including expected failure-path traces,
to each module's `target/surefire-reports/*-output.txt`. Failures and summaries
remain visible in Maven. Use `-Dmaven.test.redirectTestOutputToFile=false` to
stream test logs to the console while debugging.

Set `HMDM_TEST_PG_URL` to a PostgreSQL JDBC URL for a test database before running
`mvn package -Dsurefire.timeout=120` to include the device group, Device Log and
push schedule mapper tests and index definition checks. These tests use
session-local temporary tables. Run `bash tests/shared-libs-validation.sh`, `bash tests/installer-preflight.sh`, and
`bash tests/deployment.sh` to check shared-library exclusions, installer preflights,
migration and updater behavior using private fixtures and stubbed host commands.
Run `bash tests/https-renewal.sh` with OpenSSL and Python 3 to exercise native PEM
certificate installation, connector detection, and renewal without changing firewall
rules or restarting Tomcat.
