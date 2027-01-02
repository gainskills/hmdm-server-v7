# Deploying Headwind MDM

This is the deployment guide for prebuilt releases. `release.sh` copies this
file to `hmdm-install/README.md` in the ZIP; it must work without a source checkout.
The repository's root `README.md` is the project overview, and `BUILD.md` covers
source builds, developer compatibility notes and regression commands.

Keep the versioned WAR and `lib/*.jar` together. Back up PostgreSQL, the Tomcat
configuration, application data and local templates before upgrading. Never use
the fresh installer to upgrade a database: it can drop existing tables.

## Ubuntu 24.04 or later

Use Java 25 or later, Tomcat 11, PostgreSQL and Python 3. Start the Tomcat
systemd service before running the installer. The installer checks Tomcat and
Java before offering to erase a database. If apt lacks `tomcat11`, install an
Apache Tomcat 11 release and configure its service first. Verify both versions
in Tomcat's startup log before upgrading an existing WAR.
Standalone plugin hosts have the same Java and Tomcat requirements. Create a database and its
owner first. From the extracted `hmdm-install` directory, run
`sudo bash ./hmdm_install.sh`. The installer renders the selected seed SQL and
executes it after schema creation. Leave `sql.init.script.path` unset here.
The installer copies `install/emails` to the installation directory. Edit those
copies for local branding. Keep `_LANGUAGE_` in all six `email.*` paths.

After a fresh installation, sign in with the initial credentials printed by the
installer and change the administrator password immediately. Verify the public
URL and HTTPS before provisioning devices.

### Installer environment variables

`hmdm_install.sh` installs `logback-hmdm.xml` (30-day rotation for application and audit logs) and accepts [`TWOFACTOR_ENCRYPTION_KEY`](#protect-enrollment-secrets), `MQTT_SERVER_URI`, `MQTT_DEVICE_URI`, `MQTT_EXTERNAL`, `MQTT_BIND_HOST`, `MQTT_ADMIN_PASSWORD`, `MQTT_CA_PATH`, `SSL_PEM_KEY_PATH`, `SSL_PEM_CERT_PATH`, and `SSL_PEM_CONFIG_PATH`.

With no overrides it defaults `MQTT_SERVER_URI` to `$BASE_DOMAIN:31000` (legacy server-only) and generates a random embedded broker password. For an external broker, provide `MQTT_ADMIN_PASSWORD`. For embedded TLS, provision readable PEM files before running the installer and pass `SSL_PEM_KEY_PATH` and `SSL_PEM_CERT_PATH`. Keep `SSL_PEM_CONFIG_PATH` separate from both inputs.

Before the database reset prompt, the installer checks any nonempty MQTT endpoint overrides using `install/check-mqtt-uri.py` (Python 3.8+ required for overrides), validates the admin password, and checks embedded TLS file access as the Tomcat user.

## Network access and proxies

Set optional `<Parameter>` entries inside the deployed core application's Tomcat
`<Context>` (`conf/Catalina/localhost/ROOT.xml` for `/`, or `mdm.xml` for `/mdm`).
The release's `install/context_template.xml` lists all parameters. Adapt these
example addresses and restart Tomcat after editing the descriptor:

```xml
<Parameter name="proxy.addresses" value="192.0.2.10"/>
<Parameter name="proxy.ip.header" value="X-Real-IP"/>
<Parameter name="device.allowed.address" value="198.51.100.0/24,203.0.113.20"/>
<Parameter name="ui.allowed.address" value="203.0.113.20"/>
```

| Parameter | What it controls |
| --- | --- |
| `proxy.addresses` | Comma-separated trusted proxy peer IPs as seen by Tomcat. Headwind also trusts forwarding headers when the peer matches the connector's local address. |
| `proxy.ip.header` | Client-IP header for access checks and reporting; defaults to `X-Real-IP`. An absent or blank header falls back to the peer address. |
| `device.allowed.address` | IPs/CIDRs for core `/rest/public/*`, device notification/polling and `/files/*` routes. This also covers login under `/rest/public/*`. |
| `ui.allowed.address` | IPs/CIDRs for the panel, panel-only public endpoints and core private REST API. Configure standalone plugin access controls separately. |
| `cors.allowed.origins` | Browser origins allowed to read core REST responses: `*` (legacy default), or a comma-separated list such as `https://mdm.example.com,https://admin.example.com:8443`. This is not an IP allowlist or authentication control. |

Empty allowlists add no IP restriction. If using both, include administrators in
both. Test panel login, device sync and downloads from allowed and disallowed
networks. At the trusted proxy, overwrite the selected header with the verified
client IP and restrict direct Tomcat access. For `X-Forwarded-For`, Headwind reads
the first entry; rebuild it at the trust boundary. Keep HTTPS enabled for the
panel and device API.

For CORS restrictions, set `cors.allowed.origins` in the same context descriptor.
A missing value, a blank value or a single unresolved placeholder retains wildcard access.
A list containing unresolved placeholders fails startup.
Explicit entries must be complete HTTP(S) origins without paths, trailing slashes,
credentials, queries or fragments; malformed lists stop initialization before the installer's success signal instead of
falling back to wildcard access. Only a matching origin receives
`Access-Control-Allow-Origin`, and restrictive responses include `Vary: Origin`.
Cookies are not enabled for cross-origin use (`Access-Control-Allow-Credentials`
is not sent). Same-origin console and native Android requests remain subject to
the existing authentication and network checks.

Standard core `/rest/public/*` and `/rest/private/*` CORS preflights are answered
after their IP checks and before session authentication. Allowed methods remain
`GET, POST, DELETE, PUT`; allowed request headers remain `Content-Type, api_key,
Authorization`. Disallowed preflights return 403 without invoking a resource.
Other REST paths retain their downstream OPTIONS handling, including legacy
plugin routes. The core CORS filter does not configure independently deployed
standalone WARs; test/configure their browser origins separately. CORS does not
prevent direct HTTP requests or repair missing device authentication.

HTTP allowlists do not cover MQTT; there is no `mqtt.allowed.address` parameter.
`mqtt.bind.host` selects the embedded broker's local interface. Restrict exposed
MQTT ports at the firewall/TCP ingress while keeping the server publisher
reachable. Keep `mqtt.auth=1` and use TLS. Embedded TLS uses an `ssl://`
`mqtt.server.uri` and Tomcat-readable `ssl.pem.key.path` and `ssl.pem.cert.path`.
Devices share the MQTT login; topic checks match a client-supplied client ID,
not an individually authenticated device identity. TLS protects transport but
does not remove this limitation. Do not expose the broker to untrusted clients
on the assumption that topic matching alone isolates devices.
External broker authentication, TLS and networking are configured on the broker;
see `install/mosquitto/README.md` in the extracted release. Embedded Artemis caps
idle timeout at a nominal 16 minutes; external brokers enforce their own timeout.
For HTTP long polling, set the proxy's upstream read timeout above
`polling.timeout` (60 seconds by default).

## Upgrades

From the extracted release directory, check `bash install/check-shared-libs.sh lib "$CATALINA_BASE/lib"`,
resolve conflicts and replace the matching libraries and WAR with Tomcat stopped.
Remove any old bundled `jakarta.mail-<version>.jar`; the release supplies
`jakarta.mail-api` and `angus-mail` instead.
Keep the existing context name and configuration. Review new templates against
your custom copies.

### Compatibility checks

This release changes JWT signing-key derivation. JWTs and Remember Me tokens
issued with the old key format become invalid even when `jwt.secretkey` stays
the same. Renew JWTs used by API integrations. This alone does not invalidate
database or native Tomcat browser sessions. Upgrade all nodes together to avoid
intermittent authentication failures from mixed key formats.

External MQTT plugins that construct `MqttEnvelope` with a Paho message or call
`MqttThrottledSender.setClient(MqttClient)` must be rebuilt for the HiveMQ API
before deployment; the old signatures are binary-incompatible. Plugins using
only existing `PushService` methods need no MQTT API changes. Obtain matching
plugin builds from their maintainer and test them with the new shared libraries.

### WAR-only updates

Use the installed `update-web-app.sh` only when the shared libraries already
match the new WAR. It requires Python 3 and a running Tomcat 11 service on
Java 25 or later. It validates the staged archive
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

### Tomcat 9 migration

From the extracted release directory run `sudo bash ./migrate.sh` after backing
up PostgreSQL and the Tomcat installation. The script installs the Java
25 package if `JAVA_HOME` is unset. If the package is unavailable, install Java
25 separately and pass its absolute path as `JAVA_HOME` when running migration.
Migration copies `work/` and `ssl/` to Tomcat 11. Custom storage outside those directories stays in place,
even under the Tomcat 9 installation. Check the migrated context and updater
before removing old directories.

Migration makes configuration directories `0750` and configuration files `0640`,
owned by `root` and the configured Tomcat group, including files extracted as
`0600` from Apache archives. Tomcat needs read access, not ownership of `conf/`.

Migration disables Tomcat 9 before starting Tomcat 11, which can change the
database schema before startup completes. If startup fails, leave Tomcat 9
disabled while investigating. To roll back, stop Tomcat 11 and restore the
pre-migration database backup before re-enabling and starting Tomcat 9.

If Tomcat terminates HTTPS, plan the cutover before running migration: the old
connector is saved in `server.xml.tomcat9.bak`, and the Tomcat 11 connector needs
its own PEM configuration. Replace legacy certificate-renewal and CPU monitor
scripts from the release, carrying over site settings. Verify HTTPS from a
client and test certificate renewal before retiring the old setup.
### Certificate renewal

For Let's Encrypt renewals, keep Python 3 installed so the renewal script can inspect
the active connector in Tomcat's `conf/server.xml`. Both Tomcat 11 HTTPS and
embedded MQTT TLS use native PEM files installed atomically in `$TOMCAT_HOME/ssl/`
(`<domain>.key.pem` at `0640` and `<domain>.fullchain.pem` at `0644`), referenced by
`certificateKeyFile` and `certificateFile` without `keytool` or JKS keystores.
If an existing connector still uses a legacy `.jks` keystore, the renewal script prints
a warning so you can switch it to native PEM.

## Multi-factor authentication (MFA)

The core WAR includes authenticator-app TOTP for browser password logins.
Headless JWT login intentionally does not require TOTP, including for accounts
with browser MFA enabled. Browser MFA therefore does not protect password-only
API login. For automation, use a dedicated account with only the necessary
permissions, keep its credentials/tokens private, and use HTTPS and ingress
restrictions. Verify route and secret compatibility before deploying an external
`twofactor` plugin alongside the core.

The existing API contract is preserved: `POST /rest/public/jwt/login` accepts
JSON `login` and the existing MD5-digest `password` field, returning the token
as JSON `id_token` and in the `Authorization: Bearer …` response header.
Clients send that bearer header on later private API requests; browser cookies
and TOTP codes are not required for bearer-only authentication. Current database
permissions, tenant scope, forced-password-reset restrictions, token expiration
and credential-generation revocation still apply. Cookie-based browser access
is a separate authentication path; future CSRF protection must not require
browser CSRF tokens from bearer-only API clients. Password-storage migrations
must preserve this request format unless a separate API migration is approved.

### Protect enrollment secrets

`twofactor.encryption.key` encrypts newly generated secrets in PostgreSQL.
An empty key leaves them in plaintext. Adding a key later leaves existing
plaintext secrets unchanged. Preserve the original key across upgrades,
container replacements and database restores. Losing or replacing it prevents
verification of encrypted enrollments. There is no automatic key rotation.

Generate a key **once**, outside the build checkout/image, and keep it in protected
storage with a separate backup, for example:

```bash
umask 077
# Use a new filename; do not overwrite an existing deployment's key.
(set -o noclobber; openssl rand -hex 32 > twofactor.key)
```

For a fresh Ubuntu install, export `TWOFACTOR_ENCRYPTION_KEY` from that protected
file and preserve it when invoking the installer:

```bash
export TWOFACTOR_ENCRYPTION_KEY="$(cat twofactor.key)"
sudo --preserve-env=TWOFACTOR_ENCRYPTION_KEY bash ./hmdm_install.sh
unset TWOFACTOR_ENCRYPTION_KEY
```

The installer writes the key to the deployed context descriptor with mode `0640`.
On an existing deployment, add or update the `twofactor.encryption.key` parameter
in its existing descriptor and restart Tomcat; **do not rerun the fresh installer**.
Use the original key if encrypted enrollments already exist. For a local Maven
deployment, `server/build.properties` supplies this active parameter to
`server/target/context.xml`; keep both files private. Supply its raw value in Java
properties syntax, not XML entities. The Maven `initialize` phase fills it using
the JDK XML serializer, preserving special characters and token-like text.
Production releases exclude
the generated context, so configuring a build property does not configure the
Docker image or installed server.

### Enable MFA for existing users

1. In the target customer account, open **Settings → General and language settings**.
   Under **Security settings**, select **Two-factor authentication** and save.
   This requires the `settings` permission. The switch applies to the customer,
   including administrators. Configuring the encryption key alone leaves the switch unchanged.
2. Ask users to sign out and sign back in with their password. Existing sessions
   stay open. Users who must change their password first should complete that
   step and sign in with the new password.
3. On first enrollment, scan the QR code with an authenticator app, enter the
   current six-digit code and select **Verify**. Keep the QR code private.
   Already enrolled users enter a code from their existing authenticator.
4. Sign out and sign in again to check that the console requests a code without
   another QR scan. Test with the deployed session provider and repeat after
   replacing a container with the same database and key.

If a user loses their authenticator, verify their identity before an authorized
administrator sets a new password for them under **Settings → Users**. This
clears that user's enrollment. With MFA enabled, the next password login starts
setup again. Editing other account details or using an email recovery link
preserves enrollment.

Keep the server and authenticator clocks synchronized.

The built-in MFA limiter permits five failed verifications per account in a
five-minute window across browser sessions on one process. The fifth failure
ends that pending session; wait for the original window to expire and log in
again. Its 10,000-account capacity rejects new admissions until entries expire
rather than dropping active restrictions. A restart clears the map, and another
backend has its own map. Do not treat it as distributed or persistent enforcement.

### Recovery and signup operations

Recovery emails have a 60-second resend cooldown and expire after 24 hours, even
when a password change is required. Tokens are single-use. Administrator-required
links without an issuance timestamp remain valid until used or replaced; older
administrator links with a recovery timestamp follow the 24-hour rule. Reissue
expired links. Failed mail delivery does not restore an older token or retry.

If signed in as A while resetting B, the console signs A out after a successful
reset; it never signs in as B. If sign-out cannot be confirmed, the reset still
succeeded: retry sign-out or close the browser before sharing it. Ordinary email
reset completion also confirms logout when the browser identity is unknown; the
in-progress forced-reset journey keeps its existing behavior. Invalid links offer
a new-link action, loading failures offer retry, and signed-in visitors can
explicitly log out to use anonymous recovery routes.

Signup canonicalizes email and claims its verification token once. If account
creation fails after that claim, check for partially created accounts and request
a fresh link rather than replaying it. Test SMTP and link routing under the
deployed context.

## Rotating `hash.secret` (`SHARED_SECRET`)

The server's `hash.secret` and launcher's build-time `SHARED_SECRET` must match.
The server accepts only one secret at a time. With `secure.enrollment=1`, it
requires signatures for sync configuration, device notification/polling and
non-launcher `/files/*` downloads. Existing devices may still submit unsigned
`/rest/public/sync/info` reports for launcher compatibility; missing signatures
cannot create devices through that route. Unsigned Device Info, Device Log and
messaging acknowledgement routes do not acquire sender authentication from this
setting; however, signed Device Log requests (for example from `v0.1.1+`
launchers) fail with `PERMISSION_DENIED` on secret mismatch. Keep their network
exposure restricted. The server also signs sync responses and derives the shared
`hmdm` MQTT password from `hash.secret`.

Changing only the server secret locks deployed launchers out of signed sync,
downloads and authenticated MQTT. Coordinate rotation:

1. Generate a strong secret (for example, `openssl rand -hex 32`) and store it
   outside git, shell history and process arguments.
2. If `secure.enrollment=1`, temporarily set it to `0` in the deployed context and
   restart Tomcat. Keep HTTPS and HTTP/network access controls active. With
   `mqtt.auth=1`, launchers using a different secret cannot connect to MQTT, but
   can continue HTTP sync during this window.
3. Build the launcher with the new `SHARED_SECRET`, a higher `versionCode` and
   the **same Android signing key**. Upload it in **Applications**, test a pilot
   configuration, then assign it to production configurations.
4. Check **Devices → Launcher version** until active devices converge. Devices
   still offline at cutover need manual APK installation or re-enrollment.
5. Update `hash.secret` in the deployed context (and local build properties if
   applicable). For external Mosquitto, update `mqtt/config/passwd` with the
   derived password and reload/restart the broker. Embedded Artemis recalculates
   it on restart. Restore `secure.enrollment=1` if used, and restart Tomcat.
6. Verify sync without signature-mismatch warnings, MQTT delivery, configuration
   file downloads and new device enrollment.

## Fail2ban

Install Fail2ban on the Linux host or ingress that can actually block incoming
client connections. The examples below are operator-run configuration, not steps
performed by `release.sh` or the installer. Keep an out-of-band administrative
session available while testing.

1. Keep the **Audit** plugin enabled for password and JWT login auditing. Built-in
   MFA failures write directly to `AuditLogger`. Use the supplied Logback template
   with the application's `logback.config` parameter pointing to the rendered
   file. Its dedicated audit file is `<base.directory>/logs/audit.log`, normally
   `/var/lib/tomcat11/work/logs/audit.log` for an installer deployment. It is not
   `catalina.out`; adapt the path if using custom storage or logging.
2. Set `proxy.addresses` to the trusted proxy peer IPs seen by Tomcat and
   `proxy.ip.header` to the header carrying the verified client IP (`X-Real-IP`
   by default). At a trusted proxy, overwrite that header with the client IP and
   prevent untrusted direct access to Tomcat. Confirm a failed test login records
   the test client's address, not the proxy/container address or a spoofed header.
3. Create `/etc/fail2ban/filter.d/hmdm-auth.conf`:

   ```ini
   [Definition]
   datepattern = ^%%Y\.%%m\.%%d %%H:%%M:%%S\.%%f
   failregex = ^(?!.*\bipAddress=.*\bipAddress=)\s*INFO\s+createTime=\d+, userId=(?:null|\d+), login='.*', ipAddress='<HOST>', action='plugin\.audit\.action\.(?:user\.login|jwt\.login|twofactor\.verify)', errorCode='[12]', payload='.*'$
   ignoreregex =
   ```

   This matches the supplied Logback pattern and single-line audit format:
   `errorCode='1'` is an application error; `2` is a non-200 response; successful
   records (`0`) are not counted. Server errors can also count, so investigate
   service failures before increasing ban durations. The filter rejects ambiguous
   lines with repeated `ipAddress=` fields rather than risk banning an address
   injected into a login or payload. Such lines are not counted: complement
   Fail2ban with ingress rate limits rather than relying on log parsing alone.
   Do not loosen the anchors or use a general `.*<HOST>` payload search.
4. Create `/etc/fail2ban/jail.d/hmdm-auth.local`, initially disabled:

   ```ini
   [hmdm-auth]
   enabled = false
   filter = hmdm-auth
   backend = polling
   logpath = /var/lib/tomcat11/work/logs/audit.log
   usedns = no
   port = http,https
   banaction = nftables[type=multiport]
   maxretry = 5
   findtime = 5m
   bantime = 15m
   ignoreip = 127.0.0.1/8 ::1
   ```

   Adjust `logpath`, exposed ports (for example `8080`) and firewall action for
   your host. Add only your trusted management addresses to `ignoreip`; do not
   allowlist whole client networks. Failures are counted per source IP across
   users and the listed login methods. Shared-NAT users and devices can therefore
   lose access together, including device HTTP APIs sharing those ports.
5. Check the filter against a private log copy containing failed password login,
   failed JWT login, failed MFA verification and successful/unrelated requests:

   ```bash
   sudo fail2ban-regex /var/lib/tomcat11/work/logs/audit.log /etc/fail2ban/filter.d/hmdm-auth.conf
   sudo fail2ban-client -t
   ```

   Confirm failures match with the correct IP, successes do not, and timestamps
   are recognized in the server's time zone. Avoid `--print-all-matched` when
   sharing output: audit records can contain personal data. After the checks,
   set `enabled = true` and reload the running Fail2ban service. From a disposable
   client IP outside `ignoreip`, verify that repeated failures cause a ban **and
   new connections are actually blocked**. Then inspect or undo the test ban:

   ```bash
   sudo fail2ban-client status hmdm-auth
   sudo fail2ban-client set hmdm-auth unbanip 198.51.100.25
   ```

For Docker, persist the audit **directory**, expose it read-only to the host-side
Fail2ban reader, and set `logpath` to that host path. Mounting only `audit.log`
can miss replacement files after rotation. Do not run a privileged Fail2ban in
the MDM application container. The example firewall action is for traffic
traversing the host's input path: Docker-published ports can traverse forwarding
chains instead. Select and verify an action at the actual ingress/forwarding
path for your Docker firewall backend. If a remote proxy/CDN is the network
peer, ban at that edge using its supported action; a backend firewall cannot
block the original client merely because its IP appears in an HTTP header.
Never ban the shared proxy address as a substitute.

## Building a Docker image

Use a build stage with Python 3 and Bash to unpack the ZIP, run
`python3 -I install/check-war.py hmdm-*-os.war` and check the shared libraries.
Use a fresh Tomcat 11 / Java 25 image for each version. Copy `lib/*.jar` into
Tomcat's `lib/`, the WAR into `webapps/` under the chosen context name, and
`install/` into `/opt/hmdm/defaults/`. The Ubuntu installer and updater are
unnecessary for image replacement. The following startup steps only need Bash.

Supply a rendered Tomcat context in `conf/Catalina/localhost/` matching the WAR
name. Use `install/context_template.xml` as a reference, supplying real database,
URL, MQTT, storage and logging settings at deployment time. Keep credentials out
of the image. Persist uploads and database data separately from the image.

### Runtime MFA key, UI allowlist and CORS

`twofactor.encryption.key`, `ui.allowed.address` and `cors.allowed.origins` can be supplied at runtime
through Docker environment variables. This repository does not supply a
Docker entrypoint that translates arbitrary environment variable names. Use
Tomcat 11's standard
[EnvironmentPropertySource](https://tomcat.apache.org/tomcat-11.0-doc/config/systemprops.html#Property_replacements)
instead of adding a custom renderer. In your **complete, deployed** context
descriptor, set these parameters (replace existing entries; do not duplicate them):

```xml
<Parameter name="twofactor.encryption.key" value="${TWOFACTOR_ENCRYPTION_KEY}"/>
<Parameter name="ui.allowed.address" value="${UI_ALLOWED_ADDRESS}"/>
<Parameter name="cors.allowed.origins" value="${CORS_ALLOWED_ORIGINS}"/>
```

For example, merge this fragment into your existing Compose service:

```yaml
services:
  mdm:
    environment:
      TWOFACTOR_ENCRYPTION_KEY: "${TWOFACTOR_ENCRYPTION_KEY:?Set the persistent MFA key}"
      UI_ALLOWED_ADDRESS: "${UI_ALLOWED_ADDRESS:-}"
      CORS_ALLOWED_ORIGINS: "${CORS_ALLOWED_ORIGINS:-*}"
      CATALINA_OPTS: >-
        -Dorg.apache.tomcat.util.digester.PROPERTY_SOURCE=org.apache.tomcat.util.digester.EnvironmentPropertySource
    volumes:
      - ./ROOT.xml:/usr/local/tomcat/conf/Catalina/localhost/ROOT.xml:ro
```

Export `TWOFACTOR_ENCRYPTION_KEY` from the same protected key file before running
Compose. Keep any existing `CATALINA_OPTS` flags and property sources when merging.
Adapt the Tomcat base path to your image. For `/mdm`, mount `mdm.xml` and deploy
`mdm.war` instead. Keep the `${...}` references literal in the mounted XML; Tomcat
resolves them at startup, after Maven has finished. Use the full parameter name
`ui.allowed.address`. An empty UI allowlist adds no IP restriction.

Compose reads `.env` for substitution; the `environment` mapping above passes the
value into the container. For example, put
`CORS_ALLOWED_ORIGINS=https://mdm.example.com,https://admin.example.com` in `.env`.
Recreate the container after changing its environment; restarting the same
container does not apply changed Compose values. With the variable unset or
empty, the example retains `*`. Verify an allowed and a denied browser origin,
preflight, normal console login and Android sync after rollout. See
[network access and proxies](#network-access-and-proxies) for scope and limits.

Do not put the key in a Dockerfile, committed Compose file, JVM `-D` argument or
release ZIP. Container environment values are visible to administrators through
inspection; a read-only, access-controlled context descriptor containing the key
is an alternative when environment injection is unsuitable. After recreating the
container with the same key, verify an already-enrolled user's login. Also test
allowed/disallowed UI addresses if enabling the allowlist.

For `mqtt.server.uri`, `mqtt://` and `tcp://` both select plain TCP, while
`mqtts://` and `ssl://` both select TLS. An explicit scheme can also supply the
device endpoint when `mqtt.device.uri` is unset. A bare `host:port` is accepted
for the server connection and is not advertised to devices; set
`mqtt.device.uri` explicitly if the server connects using an internal Docker hostname.

Point the six `email.*` parameters to `/opt/hmdm/defaults/emails/_LANGUAGE_/`
with the filenames in the template. To override an individual file, bind mount
it read-only, for example `./welcome.txt:/opt/hmdm/defaults/emails/en/signup_body.txt:ro`.
Mounting a whole directory hides all defaults underneath it. Missing translations
fall back to English.

For a **new database only**, render the trusted seed before starting Tomcat.
Set `LOCATION` to the data directory, `ADMIN_EMAIL` to the initial administrator
address and `CLIENT_VERSION` and `CLIENT_APK` to the Android release and filename.
Export all four variables. Run as the Tomcat user with a private writable directory:

```bash
set -eu
umask 077
cd /opt/hmdm/defaults
case ${INSTALL_LANGUAGE:-en} in en|ru) ;; *) exit 1 ;; esac
bash render-sql.sh < "sql/hmdm_init.${INSTALL_LANGUAGE:-en}.sql" > /run/hmdm/init.sql
```

Set `sql.init.script.path` to `/run/hmdm/init.sql` for that first boot. To use a
custom seed, mount a trusted replacement over the selected `.sql` file read-only.
Keep substitution tokens inside single-quoted SQL literals. Start one replica and
verify that `settings` has rows and startup logs show no seed failure. The startup
task runs asynchronously when `settings` is empty. Remove the
parameter after provisioning. Leave it unset on upgrades; Liquibase handles schema
changes. Replace the image and retain only your overrides and persistent data.

## Startup checks

Check the final Liquibase update result for each module. For existing core
indexes the following paired `INFO` messages with `onFail='CONTINUE'` are normal.

- Cleanup logs `Expected '1' got '0'` when it finds no invalid index.
- Creation logs `Expected '0' got '1'` when the name already exists.

Both operations were skipped. These checks run at every startup so missing
indexes can be recreated. Investigate `Unexpected index definitions` separately.
Compare the existing table, columns, ordering and predicate with the changelog
before replacing an index. To print each update summary once in Docker, add
`-Dliquibase.command.update.showSummaryOutput=CONSOLE` to `CATALINA_OPTS`.

Keep a single active replica when using scheduled push. Each replica runs its own
scheduler against the shared database, so multiple active replicas can send the
same scheduled command more than once.

## Operating a large fleet

Connectivity reflects the last device information report, not an MQTT connection:
online for the first 45 minutes, idle until two hours, then offline. Never-reported
devices appear gray and are excluded from connectivity charts. Devices refreshes
two minutes after a search completes, pauses while hidden and refreshes on return
if stale. Manual searches run immediately. Check reporting gaps on sleeping or
power-restricted devices before interpreting offline counts.

Devices keeps its sort when settings reload. Multi-group devices occupy one row,
sorted by their first matching group alphabetically. An empty out-of-range page
is retried once at the last available page. Applications sort by name, then ID.
Configuration saves wait for successful application loading; a failed save keeps
edits for retry, and a late response cannot replace a newer editor or session.

The enrollment wizard counts reported devices and assigns the new configuration
only to unreported devices. Bulk changes can partially complete; check the result
before retrying. Group changes request a policy refresh for Device Log rules.
`POST /rest/private/devices/groupBulk` accepts `set` to add and `remove` to remove
memberships; missing or unknown actions return `ERROR` before changing devices.
Device Log refreshes every minute while visible, skips overlapping searches and
cancels superseded filter requests.

### Plugin defaults

Built-in Device Info and PostgreSQL Device Log initialize absent settings on
first access, so standalone WARs do not depend on the core's customer-created
event. Existing settings are never replaced by initialization. Missing Device
Info settings enable collection (`sendData=true`, 15-minute interval, 30-day
retention); an explicitly saved opt-out remains off.

Missing PostgreSQL Device Log settings inherit retention from customer 1 when
available, otherwise the 30-day default. Only global donor rules with no explicit
devices and no group/configuration scope are copied, using new identities.
Application-specific rules copy only when the application belongs to the new
customer or a shared/master customer. Skipped non-portable rule counts are logged
without rule contents. Saved settings, including an empty rule list, stay intact.
This does not bridge other events between standalone WARs; external persistence
providers retain their existing initialization path and require separate testing.

### Queues and monitoring

Startup recalculates application and file status in batches. Queue rejection
schedules a recovery scan that only recomputes status, never resends commands.
While updates are pending, the visible dashboard refreshes with increasing delays
up to 32 seconds. A rejected customer-created plugin task is retried once after
one second (up to 16 pending retries); check settings if admission still fails.

Profile PostgreSQL query time, JVM allocation and queue pressure before increasing
concurrency. Log uploads can fail when queues are full. Push acceptance does not
confirm device execution, and a failed bulk send may already have reached some
devices: check delivery before resending.

The optional Linux `cpu_monitor.sh` uses systemd/procfs. Set
`TOMCAT_SERVICE=tomcat11` on hosts with multiple instances. It can **restart the
service** after three consecutive five-second samples above 200% CPU, with an hour
between attempts. Two busy cores can be normal during startup; review thresholds
before enabling it. Monitor temperatures and throttling through host tools.
