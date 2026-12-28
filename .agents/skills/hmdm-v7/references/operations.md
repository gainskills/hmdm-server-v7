# Installation, upgrades and logging

## Bash 3.2+ (macOS) & Bash 5.2+ (Ubuntu 24.04 LTS+) compatibility

- Never use `${var//pattern/replacement}` when the replacement contains `&` or `\` (Bash 5.2+ `patsub_replacement` expands `&` to the matched pattern, corrupting XML entities and credentials). Use character-level escaping and single-pass left-to-right slicing (`render_context_template`).
- Never use a `sed` delimiter (e.g., `|`) that appears unescaped inside the pattern or replacement (`migrate.sh`), and escape SQL/`sed` user inputs (`$ADMIN_EMAIL`, `$LOCATION`) before templating.
- Under Bash 3.2 `set -e`, bare `[[ ... ]]` in tests does not always abort; use explicit `|| { ... exit 1; }` assertions in `tests/*.sh`.
- Defer filesystem/script mutations until after interactive confirmation prompts, check exit codes on destructive DB/download steps (`DROP TABLE`, `wget`), and keep firewall scripts (`iptables-tomcat.sh`) idempotent (`-C || -A`).

## Tomcat 10.1+ / Tomcat 11 alignment & permissions

- Align installer, migration, service units, and docs on **Tomcat 10.1+ / Tomcat 11** (preferring current production releases; avoid hardcoded `amd64` `JAVA_HOME` in `tomcat11.service`, keep `After=network-online.target postgresql.service`, `LimitNOFILE=65536`, and headless/OOM `CATALINA_OPTS`).
- Always detect Tomcat with version sorting (`sort -V | tail -n1`), never raw `ls -d /var/lib/tomcat* | tail -n1` (which picks `tomcat9` over `tomcat10`/`tomcat11`).
- Keep non-ROOT context path support consistent across `hmdm_install.sh`, `update-web-app.sh`, `install/install-updater.sh`, `install/migrate-context.py`, and `migrate.sh` (do not hardcode `ROOT.xml`, `ROOT.war`, or `$TOMCAT_HOME/work/files`).
- Keep Tomcat `bin/`, `lib/`, `conf/`, `conf/Catalina/localhost/`, `ssl/` owned by `root:$TOMCAT_USER` (`0750` dirs, `0640` secrets like `ROOT.xml`, `server.xml` backups, and TLS private keys; `0600` root-only for any legacy `.keystore_pass*` files); grant `$TOMCAT_USER` write ownership only to `work/`, `temp/`, `logs/`, `webapps/`.
- Never pass DB, SMTP, MQTT, or keystore passwords via command-line arguments (`sed`, `psql postgresql://...`, `openssl -password pass:...`) or use predictable root `/tmp/*` files — use `PGPASSWORD`, env vars, `mktemp`, and atomic `mv -fT`.
- Run `install/check-shared-libs.sh`, `install/check-war.py`, `install/check-mqtt-uri.py`, and PEM/CA `tomcat_can_read` preflights **before** any destructive DB or Tomcat step.
- In `update-web-app.sh`, canonicalize and confine `NEW_WAR_FILE` strictly inside `$FILES_DIRECTORY` (reject symlinks and non-`.war` paths) and stop Tomcat before replacing the WAR so auto-deploy never races with restart/Liquibase.
- Keep `install/logback_template.xml` logging `INFO` to rolling `MAIN_LOG_FILE` (with `maxHistory` and `totalSizeCap`) and `WARN+` to `STDOUT` (`catalina.out`).
- In operational monitoring scripts (`cpu_monitor.sh`), make email alerting best-effort, avoid hardcoded `/opt/hmdm` or `info@example.com` defaults, and sample the chosen systemd MainPID using procfs deltas. Reject malformed data, PID changes and short spikes. Keep restart cooldown and test with stubbed systemctl. CPU percentage alone cannot establish thermal throttling.

## HTTPS provisioning & renewal (Native PEM for Tomcat 10.1+/11 + MQTT)

- **Standardize new installs on Tomcat 10.1+/11 native JSSE PEM** (`<Certificate certificateKeyFile="$TOMCAT_HOME/ssl/$DOMAIN.key.pem" certificateFile="$TOMCAT_HOME/ssl/$DOMAIN.fullchain.pem" />` on `Http11NioProtocol` — no `keytool`, no `.p12`/`.jks`, no `.keystore_pass.*`, no plaintext password in `server.xml`, and no `certbot --version` `EC`/`RSA` guessing).
- In `letsencrypt-ssl.sh`, stage PEM files privately on the same filesystem (`mktemp` under `$TOMCAT_HOME/ssl/`), set `0640 root:$TOMCAT_USER` on `$DOMAIN.key.pem` and `0644 root:$TOMCAT_USER` on `$DOMAIN.fullchain.pem`, and replace them atomically (`mv -fT`). The exact same PEM files can be shared directly with embedded Artemis MQTT (`ssl.pem.key.path` / `ssl.pem.cert.path` with `sslAutoReload=true`) and external Mosquitto TLS.
- Restore any HTTP redirect removed for Certbot via an exit trap even if renewal fails. Exercise renewal and connector configuration with `tests/https-renewal.sh` using isolated fixtures.
