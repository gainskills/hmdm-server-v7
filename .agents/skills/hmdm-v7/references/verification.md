# Verification from the repository root

For POM changes, clean the generated `target/shared-libs/` first and inspect the rebuilt JAR list for stale or duplicate dependencies. To exercise the PostgreSQL mapper tests, set `HMDM_TEST_PG_URL` to a test database as described in [BUILD.md](../../../../BUILD.md). Report skipped checks.

For compiler or build-tool changes, run `mvn clean install -Pfrontend -Dsurefire.timeout=120` with Maven 3.10 on JDK 25 and JDK 27. Record `mvn -version` for each run and verify that generated project classes target Java 25 (class-file major version 69). Rebuild standalone plugin WARs against the same reactor revision before live startup checks.

Run the full checks for implementation changes. Use each script as a separate Bash syntax input and run Angular in a subshell so the remaining paths resolve from the repository root.

```bash
mvn package -Dsurefire.timeout=120
(cd server/src/main/web && ./node_modules/.bin/ng test core --watch=false --browsers=ChromeHeadless)
/bin/bash install/check-shared-libs.sh target/shared-libs target/shared-libs
"${JAVA_HOME:+$JAVA_HOME/bin/}java" -cp 'target/shared-libs/*' tests/SharedLibraries.java
for script in release.sh install/render-sql.sh hmdm_install.sh migrate.sh update-web-app.sh logrotate.sh cpu_monitor.sh \
    letsencrypt-ssl.sh iptables-tomcat.sh install/check-shared-libs.sh \
    install/check-tomcat.sh install/install-updater.sh plugin-dev/create-plugin-simple.sh tests/*.sh; do
    /bin/bash -n "$script" || exit 1
done
/bin/bash tests/installer-preflight.sh
/bin/bash tests/deployment.sh
/bin/bash tests/shared-libs-validation.sh
/bin/bash tests/cpu-monitor.sh
python3 -B -c "import ast
for p in ('install/check-mqtt-uri.py', 'install/migrate-context.py', 'install/check-war.py'):
    ast.parse(open(p).read())"
git diff --check
```

For HTTPS changes also run `/bin/bash tests/https-renewal.sh`. For packaging or config changes inspect `server/target/launcher.war`, `target/shared-libs/`, standalone plugin `web.xml` class references, and `server/target/context.xml` (confirm no unintended `${...}` placeholders remain). Report what was verified from source, built artifacts and runtime tests separately.

For release changes run `./release.sh` and inspect the ZIP against the clean build. Verify the matching WAR and libraries, installer helpers, both seed languages and six email templates per language. Exclude generated contexts and local configuration. For JDK selection changes, also test with `JAVA_HOME` pointing to a supported JDK and an older `java` first on `PATH`. Test seed rendering and email fallback separately from live Docker startup.

## Build cache and dependency checks

After frontend build changes, run `mvn clean package -Pfrontend` from the reactor root, then `mvn package` again. Inspect `skip.web.build` for each module. Verify that changes to the lockfile and pnpm workspace configuration trigger a rebuild. Check for both `index.html` and `remoteEntry.json` in the core's `dist/core/browser`: an older packaged copy can mask a missing file in `dist`. Run `pnpm audit` and `pnpm audit --prod` for all eight workspaces and distinguish build-tool advisories from shipped code.

After changing the simple plugin template, generate one standalone WAR and one embedded JAR in a disposable checkout. Exercise both device action choices. From its root, run `mvn -pl ui-library,plugins/<id> -am package` for each without overriding the generated packaging. Check both archives for `remoteEntry.json` and the initializer class. Verify that only the JAR adds a server dependency. Check the WAR for `WEB-INF/web.xml` and `META-INF/context.xml` and confirm the ZIP contains no external plugin context descriptor.

For deployment-order changes, cold-restart with the plugin WARs already installed and the non-ROOT core descriptor in the Host's `configBase`. Verify core deployment finishes before the plugins start.

For changes affecting built-in standalone plugins, assemble test WARs with Maven's `war:war` goal using each module's built frontend and standalone descriptor. Deploy them after a non-ROOT core starts, with `crossContext="true"` and `core.context.path` set to the core path. Omit the corresponding embedded JARs to avoid duplicate jobs. Check the initializer log, federation manifest, and an authenticated REST endpoint in each standalone context. Report cold-start deployment order separately; Tomcat may start a standalone context before a non-ROOT core is available.
