# Installation, upgrades and logging

## Bash 3.2+ (macOS) & Bash 5.2+ (Ubuntu 24.04 LTS+) compatibility

- Never use `${var//pattern/replacement}` when the replacement contains `&` or `\` (Bash 5.2+ `patsub_replacement` expands `&` to the matched pattern, corrupting XML entities and credentials). Use character-level escaping and single-pass left-to-right slicing (`render_context_template`).
- Under Bash 3.2 `set -e`, bare `[[ ... ]]` in tests does not always abort; use explicit `|| { ... exit 1; }` assertions in `tests/*.sh`.

## Tomcat detection & permissions

- Always detect Tomcat with version sorting (`sort -V | tail -n1`), never raw `ls -d /var/lib/tomcat* | tail -n1` (which picks `tomcat9` over `tomcat10`/`tomcat11`).
- Keep Tomcat `bin/`, `lib/`, `conf/`, `ssl/` owned by `root:$TOMCAT_USER` (`0750` dirs, `0640` secrets like `ROOT.xml` and keystores); grant `$TOMCAT_USER` write ownership only to `work/`, `temp/`, `logs/`, `webapps/`.
- Never pass DB, SMTP, MQTT, or keystore passwords via command-line arguments (`sed`, `psql postgresql://...`, `openssl -password pass:...`) or use predictable root `/tmp/*` files — use `PGPASSWORD`, env vars, `mktemp`, and atomic `mv -fT`.
- Run `install/check-shared-libs.sh`, `install/check-mqtt-uri.py`, and PEM/CA `tomcat_can_read` preflights **before** any destructive DB or Tomcat step.
- In `update-web-app.sh`, canonicalize and confine `NEW_WAR_FILE` strictly inside `$FILES_DIRECTORY` (reject symlinks and non-`.war` paths) before installing as root.
- Keep `install/logback_template.xml` logging `INFO` to rolling `MAIN_LOG_FILE` (with `maxHistory` and `totalSizeCap`) and `WARN+` to `STDOUT` (`catalina.out`).
- In operational monitoring scripts (`cpu_monitor.sh`), make email alerting best-effort so missing `mail` never blocks recovery actions under `set -euo pipefail`.

## HTTPS renewal

Reuse the active connector password. Keep the domain password file root-only (0600). Build the keystore privately on the same filesystem and replace it atomically only after conversion succeeds. Restore any HTTP redirect removed for Certbot even if renewal fails. Exercise this with `tests/https-renewal.sh` using isolated fixtures.
