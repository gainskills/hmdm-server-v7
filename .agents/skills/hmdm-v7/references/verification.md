# Verification from the repository root

For POM changes, clean the generated `target/shared-libs/` first and inspect the rebuilt JAR list for stale or duplicate dependencies. To exercise the PostgreSQL mapper tests, set `HMDM_TEST_PG_URL` to a test database as described in [BUILD.md](../../../../BUILD.md). Report skipped checks.

For compiler or build-tool changes, run a clean reactor build with Maven 3.10 on both JDK 21 and JDK 27. Record `mvn -version` for each run and verify that the generated classes still target Java 21 (class file major version 65).

Run the full checks for implementation changes. Use each script as a separate Bash syntax input and run Angular in a subshell so the remaining paths resolve from the repository root.

```bash
mvn package -Dsurefire.timeout=120
(cd server/src/main/web && ./node_modules/.bin/ng test core --watch=false --browsers=ChromeHeadless)
/bin/bash install/check-shared-libs.sh target/shared-libs target/shared-libs
for script in release.sh install/render-sql.sh hmdm_install.sh migrate.sh update-web-app.sh logrotate.sh cpu_monitor.sh \
    letsencrypt-ssl.sh iptables-tomcat.sh install/check-shared-libs.sh \
    install/install-updater.sh plugin-dev/create-plugin-simple.sh tests/*.sh; do
    /bin/bash -n "$script" || exit 1
done
/bin/bash tests/installer-preflight.sh
/bin/bash tests/deployment.sh
/bin/bash tests/check-shared-libs.sh
/bin/bash tests/cpu-monitor.sh
python3 -B -c "import ast
for p in ('install/check-mqtt-uri.py', 'install/migrate-context.py', 'install/check-war.py'):
    ast.parse(open(p).read())"
git diff --check
```

For HTTPS changes also run `/bin/bash tests/https-renewal.sh`. For packaging or config changes inspect `server/target/launcher.war`, `target/shared-libs/`, standalone plugin `web.xml` class references, and `server/target/context.xml` (confirm no unintended `${...}` placeholders remain). Report what was verified from source, built artifacts and runtime tests separately.

For release changes run `./release.sh` and inspect the ZIP against the clean build. Verify the matching WAR and libraries, installer helpers, both seed languages and six email templates per language. Exclude generated contexts and local configuration. Test seed rendering and email fallback separately from live Docker startup.

## Build cache and dependency checks

After frontend build changes, run `mvn clean package -Pfrontend` from the reactor root, then `mvn package` again. Inspect `skip.web.build` for each module. Verify that changes to the lockfile and pnpm workspace configuration trigger a rebuild. Check for both `index.html` and `remoteEntry.json` in the core's `dist/core/browser`: an older packaged copy can mask a missing file in `dist`. Run `pnpm audit` and `pnpm audit --prod` for all eight workspaces and distinguish build-tool advisories from shipped code.

After changing the simple plugin template, generate plugins with and without a device action in a disposable checkout. From its root, run `mvn -pl ui-library,plugins/<id> -am package -Pwar` for each. Check that each WAR contains `remoteEntry.json`, `WEB-INF/web.xml`, and the initializer class named in the descriptor.
