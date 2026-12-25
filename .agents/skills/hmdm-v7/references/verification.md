# Verification from the repository root

For POM changes, clean the generated `target/shared-libs/` first and inspect the rebuilt JAR list for stale or duplicate dependencies. To exercise the PostgreSQL mapper tests, set `HMDM_TEST_PG_URL` to a test database as described in [BUILD.md](../../../../BUILD.md). Report skipped checks.

Run the full checks for implementation changes. Use each script as a separate Bash syntax input and run Angular in a subshell so the remaining paths resolve from the repository root.

```bash
mvn package -Dsurefire.timeout=120
(cd server/src/main/web && ./node_modules/.bin/ng test core --watch=false --browsers=ChromeHeadless)
/bin/bash install/check-shared-libs.sh target/shared-libs target/shared-libs
for script in hmdm_install.sh migrate.sh update-web-app.sh logrotate.sh cpu_monitor.sh \
    letsencrypt-ssl.sh install/check-shared-libs.sh tests/*.sh; do
    /bin/bash -n "$script" || exit 1
done
/bin/bash tests/installer-preflight.sh
/bin/bash tests/check-shared-libs.sh
python3 -B -c "import ast; ast.parse(open('install/check-mqtt-uri.py').read())"
git diff --check
```

For HTTPS changes also run `/bin/bash tests/https-renewal.sh`. For packaging or config changes inspect `server/target/launcher.war`, `target/shared-libs/`, standalone plugin `web.xml` class references, and `server/target/context.xml` (confirm no unintended `${...}` placeholders remain). Report what was verified from source, built artifacts and runtime tests separately.
