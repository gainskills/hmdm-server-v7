# Installation, upgrades and logging

## Bash 3.2+ (macOS) & Bash 5.2+ (Ubuntu 24.04 LTS+) compatibility

- Never use `${var//pattern/replacement}` when the replacement contains `&` or `\` (Bash 5.2+ `patsub_replacement` expands `&` to the matched pattern, corrupting XML entities and credentials). Use character-level escaping and single-pass left-to-right slicing (`render_context_template`).
- Never use a `sed` delimiter (e.g., `|`) that appears unescaped inside the pattern or replacement (`migrate.sh`), and escape SQL/`sed` user inputs (`$ADMIN_EMAIL`, `$LOCATION`) before templating.
- XML output needs XML escaping before sed replacement escaping, including
  Logback paths. Parse the generated Logback XML with an ampersand storage path;
  a text substitution assertion alone misses malformed XML.
- Under Bash 3.2 `set -e`, bare `[[ ... ]]` in tests does not always abort; use explicit `|| { ... exit 1; }` assertions in `tests/*.sh`.
- Defer filesystem/script mutations until after interactive confirmation prompts, check exit codes on destructive DB/download steps (`DROP TABLE`, `wget`), and keep firewall scripts (`iptables-tomcat.sh`) idempotent (`-C || -A`).

## Tomcat 11 alignment & permissions

- Align installer, migration, service units, and docs on **Tomcat 11** (use a current production release; avoid hardcoded `amd64` `JAVA_HOME` in `tomcat11.service`, keep `After=network-online.target postgresql.service`, `LimitNOFILE=65536`, and headless/OOM `CATALINA_OPTS`).
- Require Java 25 or later and Tomcat 11 for the core WAR and standalone plugin hosts. On Ubuntu the installer and installed WAR updater share `install/check-tomcat.sh` to check the configured runtime before stopping the service or making destructive changes. Migration pins the new unit to the installed JDK and leaves system-wide Java alternatives unchanged.
- In the installer and WAR updater, limit automatic discovery to `/var/lib/tomcat11*` and use version sorting (`sort -V | tail -n1`).
- Keep non-ROOT context path support consistent across `hmdm_install.sh`, `update-web-app.sh`, `install/install-updater.sh`, `install/migrate-context.py`, and `migrate.sh` (do not hardcode `ROOT.xml`, `ROOT.war`, or `$TOMCAT_HOME/work/files`).
- Keep Tomcat `bin/`, `lib/`, `conf/`, `conf/Catalina/localhost/`, `ssl/` owned by `root:$TOMCAT_USER` (`0750` dirs, `0640` secrets like `ROOT.xml`, `server.xml` backups, and TLS private keys; `0600` root-only for any legacy `.keystore_pass*` files); grant `$TOMCAT_USER` write ownership only to `work/`, `temp/`, `logs/`, `webapps/`.
- Apache archives can extract `conf/` as `0700` and its files as `0600`.
  Normalize the entire configuration subtree to group-readable modes before
  migration cutover; test archive modes rather than permissive fixture defaults.
- Never pass DB, SMTP, MQTT, or keystore passwords via command-line arguments (`sed`, `psql postgresql://...`, `openssl -password pass:...`) or use predictable root `/tmp/*` files — use `PGPASSWORD`, env vars, `mktemp`, and atomic `mv -fT`.
- Run `install/check-shared-libs.sh`, `install/check-war.py`, `install/check-mqtt-uri.py`, and PEM/CA `tomcat_can_read` preflights **before** any destructive DB or Tomcat step.
- In `update-web-app.sh`, canonicalize and confine `NEW_WAR_FILE` strictly inside `$FILES_DIRECTORY` (reject symlinks and non-`.war` paths) and stop Tomcat before replacing the WAR so auto-deploy never races with restart/Liquibase.
- Keep `install/logback_template.xml` logging `INFO` to rolling `MAIN_LOG_FILE` (with `maxHistory` and `totalSizeCap`) and `WARN+` to `STDOUT` (`catalina.out`).
- In operational monitoring scripts (`cpu_monitor.sh`), make email alerting best-effort, avoid hardcoded `/opt/hmdm` or `info@example.com` defaults, and sample the chosen systemd MainPID using procfs deltas. Reject malformed data, PID changes and short spikes. Keep restart cooldown and test with stubbed systemctl. CPU percentage alone cannot establish thermal throttling.

## MFA keys and Fail2ban

- `twofactor.encryption.key` encrypts new TOTP secrets; `settings.twoFactor` separately enables browser MFA. Preserve the original key across upgrades/restores, do not auto-generate it at each boot, and do not claim setting it migrates plaintext enrollments. Keep headless JWT login behavior unchanged.
- Keep the active Maven and installer context parameters aligned. Maven fills the empty key attribute during `initialize` using `build/RenderContext.java`, reading raw Java properties directly and serializing XML; do not put `${twofactor.encryption.key}` back into resource-filtered XML or recursively expand the secret. The installer renders `TWOFACTOR_ENCRYPTION_KEY` through its existing single-pass XML renderer. For Docker, use Tomcat 11's `EnvironmentPropertySource` with a literal `${TWOFACTOR_ENCRYPTION_KEY}` in the deployed descriptor, just as for `${UI_ALLOWED_ADDRESS}`. Keep secrets out of images, archives, JVM arguments and logs. See [deployment instructions](../../../../install/README.md#multi-factor-authentication-mfa).
- Fail2ban reads the dedicated `AuditLogger` file, not HTTP status alone or `catalina.out`. Password/JWT audit events require Audit enabled; built-in MFA logs failures directly. Follow the [filter and rollout checks](../../../../install/README.md#fail2ban), including ignoring ambiguous duplicate IP fields, verifying trusted-proxy IP resolution, log rotation and the actual Docker/edge firewall path. A matched log line is not proof a connection is blocked. Do not enable a jail or change firewall rules without approval.

## HTTPS provisioning & renewal (Native PEM for Tomcat 11 + MQTT)

- **Standardize new installs on Tomcat 11 native JSSE PEM** (`<Certificate certificateKeyFile="$TOMCAT_HOME/ssl/$DOMAIN.key.pem" certificateFile="$TOMCAT_HOME/ssl/$DOMAIN.fullchain.pem" />` on `Http11NioProtocol` — no `keytool`, no `.p12`/`.jks`, no `.keystore_pass.*`, no plaintext password in `server.xml`, and no `certbot --version` `EC`/`RSA` guessing).
- In `letsencrypt-ssl.sh`, stage PEM files privately on the same filesystem (`mktemp` under `$TOMCAT_HOME/ssl/`), set `0640 root:$TOMCAT_USER` on `$DOMAIN.key.pem` and `0644 root:$TOMCAT_USER` on `$DOMAIN.fullchain.pem`, and replace them atomically (`mv -fT`). The exact same PEM files can be shared directly with embedded Artemis MQTT (`ssl.pem.key.path` / `ssl.pem.cert.path` with `sslAutoReload=true`) and external Mosquitto TLS.
- Restore any HTTP redirect removed for Certbot via an exit trap even if renewal fails. Exercise renewal and connector configuration with `tests/https-renewal.sh` using isolated fixtures.
