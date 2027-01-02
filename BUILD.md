# Building Headwind MDM Server and the web console

Use this guide from a source checkout. For a prebuilt ZIP, use the
[deployment guide](install/README.md).

## Upgrading an existing installation

### Authentication changes

Test login, logout, impersonation and password resets with the deployed session
provider. Rebuild external plugins against the same revision as the server.

Check [existing-user enrollment](install/README.md#enable-mfa-for-existing-users)
and [recovery and signup links](README.md#password-recovery-and-signup-links)
before rollout.

Shared DAO/password-setter methods and legacy MFA GET endpoints remain for
external plugins. Preserve the [JWT login and bearer contract](install/README.md#multi-factor-authentication-mfa)
when hardening authentication; its compatibility tests are `JWTAuthResourceTest`
and `TokenProviderTest`. Headless JWT login still has no mandatory TOTP. External
twofactor/LDAP runtime compatibility needs deployment testing with those binaries.

Review [JWT invalidation and plugin compatibility](install/README.md#compatibility-checks)
before upgrading, including API integrations that persist JWTs.

### Device reporting

The Devices page, dashboard and usage statistics now use the same
[report-age thresholds](install/README.md#operating-a-large-fleet). API clients
reading `statusCode` should handle `gray` for devices that have never reported.
Devices search filters are now stored per customer and user; reapply previous
filters once after upgrading.

### MQTT migration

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
A WAR update alone cannot upgrade those dependencies. This build updates shared
libraries including `org.json:json:20261213`, `jakarta.mail:jakarta.mail-api:2.1.5`,
`org.eclipse.angus:angus-mail:2.0.5`, and `org.glassfish.jersey.*:3.1.12`. Replace
the previous JARs from the matching release while Tomcat is stopped and check every
standalone plugin on that host.

See [upgrades and WAR rollback](install/README.md#upgrades).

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
- The enrollment wizard uses `PUT /rest/private/devices?onlyUnreported=true`
  for bulk configuration assignment. The update skips devices that have already
  reported, including those that reported during the search. The response data
  is the first assigned ID or null if none qualified. With the parameter omitted,
  bulk assignment applies to all selected accessible devices as before.
- Messaging requires a positive ID for group and configuration targets.
  Use the explicit `all` scope for a broadcast to accessible devices.
- Device Log checks the stored rule and the replacement before saving. Users
  need access to every explicit device and group. Configuration-wide and global
  rules require full device access. The same scope checks apply to deletion.
- When a request carries both a verified bearer token and a browser session,
  the audit record follows the bearer identity. Plugin access changes are
  recorded under `POST /rest/private/plugin/main/disabled` when audit is enabled.

### External MQTT plugins

Rebuild external plugins that construct `MqttEnvelope` with a Paho message or
call `MqttThrottledSender.setClient(MqttClient)` before deploying this release.
The old Paho signatures are binary-incompatible with the HiveMQ implementation.
Use `new MqttEnvelope(address, payloadBytes, mqttQos)` with HiveMQ's `MqttQos`
and pass a HiveMQ `Mqtt3BlockingClient` to `setClient`. Plugins using only the
existing `PushService` methods need no changes for this migration.

The `NotificationDAO.getPendingMessagesForDelivery(String)` overload accepts a
current or former number only when it identifies one device. Ambiguous numbers
return no messages and leave deliveries pending. Prefer the integer ID overload
when the device has already been resolved. User-scoped push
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
See [host preparation](install/README.md#ubuntu-2404-or-later) and
[Tomcat migration](install/README.md#tomcat-9-migration) for service and deployment
requirements. For a distribution archive, `tomcat11.service` is the supplied
template; set `JAVA_HOME` to the installed JDK.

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

For a new local installation, create a dedicated login and database on the
PostgreSQL host. The first command prompts for a password.

```bash
sudo -u postgres createuser --pwprompt hmdm
sudo -u postgres createdb --owner=hmdm hmdm
```

### 3. Clone the repository

    git clone https://github.com/h-mdm/hmdm-server-v7
    cd hmdm-server-v7

### 4. Create the properties file from the sample

    cp server/build.properties.example server/build.properties
    cp plugins/audit/build.properties.example plugins/audit/build.properties

Customize `server/build.properties` for the deployment. For an existing checkout,
keep local values and merge missing keys from `server/build.properties.example`.
`cors.allowed.origins=*` retains legacy browser CORS access; set a comma-separated
HTTP(S) origin list to restrict it. See [CORS scope and Docker runtime configuration](install/README.md#network-access-and-proxies).
After building, inspect active parameters in `server/target/context.xml` for
unresolved placeholders. An unresolved optional `cors.allowed.origins` retains
wildcard compatibility for older properties files. Keep `${username}` in the LDAP user DN template.
The generated context can contain credentials and should stay private.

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

Default builds omit `xtra` (the “More plugins” promotional plugin) from both the
reactor and the core WAR. To include it explicitly for development, use
`mvn install -Pmore-plugins`. Built-in MFA is part of the core and does not depend
on xtra or an external twofactor plugin. See the
[MFA configuration instructions](install/README.md#multi-factor-authentication-mfa).

Run one Maven build per checkout. Concurrent builds can remove each other's
Node installation files under `target/node/tmp`. Use separate worktrees for
parallel builds. If Node installation fails there, let other builds finish
and retry the clean build below.

For a clean build, run the following from the repository root. This removes
previously packaged bundles and rebuilds the UI kit before its consumers.

    mvn clean package -Pfrontend

Incremental builds compare each module's `target/frontend.built` timestamp with
the project sources, workspace manifests, lockfile, Angular and TypeScript
configuration, Maven configuration and built UI kit. A backend-only run with
`-Dskip.web.build=true` leaves the last successful frontend timestamps unchanged.
Use a normal build before deploying. Missing entry files also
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
It runs `mvn clean install '-Pfrontend,!more-plugins'`, validates the WAR and shared libraries,
and writes `target/hmdm-<server-version>.zip` and `target/hmdm-<server-version>.zip.sha256`. Ordinary `mvn install` still
produces `server/target/launcher.war` and `target/shared-libs/` separately.
The archive includes [deployment instructions](install/README.md), template
files and installer utilities. Keep local settings in `server/build.properties`;
the generated Tomcat context is private and excluded from the ZIP.
Release packaging disables the `more-plugins` profile and checks the WAR for
built-in MFA and the absence of an embedded `xtra` JAR. Supply the MFA key at
deployment time. Upgrades preserve plugin registrations and standalone WARs.
If **More Plugins** still appears, compare the `xtra` entry in
`rest/public/plugin/main/registered` with its deployed `remoteEntry.json`.
**Settings → Plugins** hides an unloaded `xtra` registration and preserves its
disabled preference when saving. **Functions** uses remotes loaded at console
startup. Check both after an upgrade.

### 6. Deploy the built artifact

Use the [Ubuntu instructions](install/README.md#ubuntu-2404-or-later) or
[Docker instructions](install/README.md#building-a-docker-image) from the
extracted ZIP. The archive contains its own `README.md`, installer, versioned
WAR and matching libraries.

For Windows development, build with Maven, stop a dedicated local Tomcat
instance, and run `deploy-dev.bat` from Command Prompt with `CATALINA_HOME` set.
The helper deploys at `/` using `CATALINA_BASE` (or `CATALINA_HOME` if unset). It
keeps any existing `ROOT.xml` and copies missing shared JARs. If you changed the
build properties, update the existing context yourself. Before redeploying with
changed dependencies, move obsolete Headwind JARs out of both Tomcat library
directories. Start Tomcat and open the URL configured in `base.url`.

### Runtime requirements and shared libraries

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
restart after a drop.

See [startup checks](install/README.md#startup-checks) for expected skips and definition warnings.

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
- In Docker, make sure the publisher can reach the hostname in `mqtt.server.uri`
  and that the certificate covers that hostname. `mqtt.bind.host` only selects
  the embedded listener interface.
- Embedded Artemis keeps broker queues in memory. A restart loses queued offline
  commands. For durable offline sessions, see the [Mosquitto guide](install/mosquitto/README.md).
  Verify persistence and client session settings before relying on redelivery.

- **External brokers:** Require no local server key (`ssl.pem.*` is unused). The HiveMQ publisher validates the broker certificate against the JVM truststore (or `mqtt.ca.path` when set), and Android devices validate the certificate independently.

See [installer environment variables](install/README.md#installer-environment-variables) for deployment overrides.

## Regression checks

### Coverage ownership

| Boundary | Maintained home | What it establishes |
| --- | --- | --- |
| Java services, resources and DAOs | Owning module's `src/test/java` | Authorization, orchestration, lifecycle and error contracts |
| PostgreSQL persistence | Existing environment-gated mapper/DAO fixtures | Executed SQL, tenant/filter results and transaction effects; mocks do not establish these |
| Angular features | Colocated `*.spec.ts` in core/remotes | Request ownership and UI behavior; use real controls for input, restoration and template wiring |
| Deployment/release | `tests/*.sh` and `tests/SharedLibraries.java` | Private host-command fixtures, packaging and staged classpath checks—not a live deployment |

Extend the owning scenario before creating another suite. Consolidate only when
the same failure is covered at the same boundary, retaining unique assertions.
Keep independently expected values and establish valid state before testing its
invalidation. Real-control and model-input tests, REST and DAO permission tests,
and mocked interception versus real database transactions can be complementary.
Do not remove skipped integration tests or replace them with SQL-text assertions.

### Commands and prerequisites

After building the frontend, run the core and plugin suites sequentially from the repository root.

```bash
(cd server/src/main/web && ./node_modules/.bin/ng test core --watch=false --browsers=ChromeHeadless)
for plugin in audit deviceinfo devicelog messaging push; do
    (cd "plugins/$plugin/src/main/web" && ./node_modules/.bin/ng test "$plugin" --watch=false --browsers=ChromeHeadless) || exit 1
done
```

Surefire writes test stdout and stderr, including expected failure-path traces,
to each module's `target/surefire-reports/*-output.txt`. Failures and summaries
remain visible in Maven. Use `-Dmaven.test.redirectTestOutputToFile=false` to
stream test logs to the console while debugging.

Set `HMDM_TEST_PG_URL` to a PostgreSQL JDBC URL for a test database before running
`mvn package -Dsurefire.timeout=120` to include group pagination, bulk assignment,
selected versus latest application versions, Device Log, push schedules and
index definition checks, plus Device Log list/count filters and Push retention
transactions. These fixtures use session-local temporary objects (with rollback
where a fixture needs a schema/function). An unset URL skips them; a green mocked
or SQL-binding test does not prove their database behavior. Use only an explicitly
designated disposable test database, not production credentials.

Run `bash tests/shared-libs-validation.sh`, `bash tests/installer-preflight.sh`, and
`bash tests/deployment.sh` to check shared-library exclusions, installer preflights,
migration and updater behavior using private fixtures and stubbed host commands.
Run `bash tests/release.sh` to check release payloads, MFA/xtra guards, private-file
exclusion and checksums without performing another Maven build.
`bash tests/maven-context.sh` exercises actual Maven context generation in a
private fixture, including XML-special/entity-like key values, literal property
tokens and an unset key, without reading local deployment credentials.
Run `bash tests/cpu-monitor.sh` for sampling, process-replacement and restart-cooldown
behavior using stubbed system commands. Full release/runtime verification and
change-specific integration requirements are in the
[verification guide](.agents/skills/hmdm-v7/references/verification.md).

When profiling Device Info ingestion, count the parent insert and each populated
data group separately. Generated keys come back from the parent insert; there
is no separate key query. A local PostgreSQL probe inserted 500 parent-only
records in 500 statements, or 3,000 statements with all five groups populated.

For HTTP polling, measure serialized response bytes as well as SQL statements.
A local probe with 256-byte payloads claimed 10,000 commands in one ordered read
and ten status updates and produced a 2,940,039-byte JSON response. The status
update batch size does not cap the response. These synthetic probes measure
work per request; use real backlog sizes and upload group counts to decide
whether either path needs further optimization.
Run `bash tests/https-renewal.sh` with OpenSSL and Python 3 to exercise native PEM
certificate installation, connector detection, and renewal without changing firewall
rules or restarting Tomcat.
