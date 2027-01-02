# Verification from the repository root

For POM changes, clean the generated `target/shared-libs/` first and inspect the rebuilt JAR list for stale or duplicate dependencies. To exercise the PostgreSQL mapper tests, set `HMDM_TEST_PG_URL` to a test database as described in [BUILD.md](../../../../BUILD.md). Report skipped checks.

For compiler or build-tool changes, run `mvn clean install -Pfrontend -Dsurefire.timeout=120` with Maven 3.10 on JDK 25 and JDK 27. Record `mvn -version` for each run and verify that generated project classes target Java 25 (class-file major version 69). Rebuild standalone plugin WARs against the same reactor revision before live startup checks.

Run the full checks for implementation changes. Use each script as a separate Bash syntax input and run Angular in a subshell so the remaining paths resolve from the repository root.

```bash
mvn package -Dsurefire.timeout=120
(cd server/src/main/web && ./node_modules/.bin/ng test core --watch=false --browsers=ChromeHeadless)
for plugin in audit deviceinfo devicelog messaging push; do
    (cd "plugins/$plugin/src/main/web" && ./node_modules/.bin/ng test "$plugin" --watch=false --browsers=ChromeHeadless) || exit 1
done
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
/bin/bash tests/release.sh
/bin/bash tests/maven-context.sh
/bin/bash tests/cpu-monitor.sh
python3 -B -c "import ast
for p in ('install/check-mqtt-uri.py', 'install/migrate-context.py', 'install/check-war.py'):
    ast.parse(open(p).read())"
git diff --check
```

For HTTPS changes also run `/bin/bash tests/https-renewal.sh`. For packaging or config changes inspect `server/target/launcher.war`, `target/shared-libs/`, standalone plugin `web.xml` class references, and `server/target/context.xml` (confirm no unintended `${...}` placeholders remain). Report what was verified from source, built artifacts and runtime tests separately.

For release changes run `bash tests/release.sh` (fixture build) and `./release.sh` (real build), then inspect the ZIP against the clean build. Verify built-in MFA classes, no `WEB-INF/lib/xtra-*.jar`, matching shared libraries, installer helpers, both seed languages and six email templates per language. Exclude generated contexts and local configuration. Default builds omit xtra; verify `-Pmore-plugins` adds its module and dependency, while release explicitly disables that profile. For JDK selection changes, also test with `JAVA_HOME` pointing to a supported JDK and an older `java` first on `PATH`. Test seed rendering and email fallback separately from live Docker startup.

For MFA deployment changes, exercise configured and unset key rendering, XML-special/token-like input and migration preserving the key. Inspect `server/target/context.xml` without printing secrets. Verify enrollment, later login and login after a same-key container replacement on Tomcat 11; do not substitute core unit tests for these runtime checks. For Fail2ban guidance, verify the documented regex against failures, successes and injected/duplicate fields, then use `fail2ban-regex` and a disposable client IP to check dates and actual enforcement on the deployment host. Report when Fail2ban or Docker runtime checks were unavailable.

## Cross-module checks

Focused repair regressions: `AuthenticationMutationTest` and
`UserResourceSuperAdminTest` for a stale self-service password change after admin
reset; `configuration-editor.spec.ts` for load readiness, companion-cache tenant
ownership and late saves; `DeviceStatusServiceTest` for launcher-version skipping;
`AlertWebsocketHandoffTest` and `PushSenderPollingTest` for transport handoff races;
Device Info `settings.spec.ts` for page-owned settings; `DeviceInfoDefaultsTest`
and `PostgresDeviceLogPluginSettingsDAOTest` for idempotent missing defaults.
`PostgresDeviceLogMapperSqlTest` includes opt-in PostgreSQL portable-rule copying.
`tests/deployment.sh` covers Logback XML paths and extracted Tomcat file modes.
Run full suites after focused checks. Report unconfigured PostgreSQL tests and
live standalone/concurrent admission checks as unverified, not proven by mocks.

### Authentication regressions

Run from the root with the selected build JDK:

```bash
mvn -o -pl server -am test -Dtest=AuthenticationMutationTest,TenantOwnershipValidationTest,AuthResourceTest,JWTAuthResourceTest,TokenProviderTest,UserResourceSuperAdminTest,TwoFactorResourceTest,TwoFactorServiceTest,PasswordResetResourceTest,SignupResourceTest -Dsurefire.failIfNoSpecifiedTests=false -Dsurefire.timeout=120
```

The full core Angular suite includes identity-generation, error-ownership,
component/form lifecycle, reset guard and cross-account logout regressions in
`shared/security-fixes.spec.ts`, `auth/pages/auth-flows.spec.ts` and the existing
plugin guard suite. Keep options failure, MFA success/expiry, duplicate submits,
late license/identity responses and logout failure distinct. Validate JSON/new
keys in all core locales. Cover real native-wrapper MFA completion and session
replacement, both real impersonation facade/dialog continuations after logout,
reset after failed boot identity lookup, secondary MFA options failures,
internal reset-settings failures and signed-in invalid-link recovery through
the actual guards. Validate ROOT/non-ROOT QR prefixing. The opt-in PostgreSQL
auth fixture uses session-local temporary tables, deterministic interleavings and
real mapper claim/commit checks. These checks are not a multi-connection load or
concurrency test; report unperformed database concurrency and actual
Tomcat/SMTP/browser/external twofactor/LDAP integration separately. A stale
release ZIP is not evidence for the updated source.

| Change | Exercise together |
|---|---|
| Devices search | Page controls, enrollment across page boundaries, REST limits and PostgreSQL count/order |
| Configuration and groups | Partial bulk completion, dashboard status, restricted memberships and Device Log rules after Android sync, signed uploads, legacy unsigned devices and JSON acknowledgements |
| Push and Messaging | Rejected drafts, equal timestamps, MQTT, ordered polling, integer retention days, interruption during policy reads and one count with the cleanup limit warning |
| Shared libraries and UI kit | Core, embedded remotes and standalone WARs under a non-ROOT core |
| Context parameters | Runtime consumers, templates, installation and migration |

## Build cache and dependency checks

After frontend build changes, run `mvn clean package -Pfrontend` from the reactor root, then `mvn package` again. Inspect `skip.web.build` for each module. Verify that changes to the lockfile and pnpm workspace configuration trigger a rebuild. Check for both `index.html` and `remoteEntry.json` in the core's `dist/core/browser`: an older packaged copy can mask a missing file in `dist`. Run `pnpm audit` and `pnpm audit --prod` for all eight workspaces and distinguish build-tool advisories from shipped code.

After changing the simple plugin template, generate one standalone WAR and one embedded JAR in a disposable checkout. Exercise both device action choices. From its root, run `mvn -pl ui-library,plugins/<id> -am package` for each without overriding the generated packaging. Check both archives for `remoteEntry.json` and the initializer class. Verify that only the JAR adds a server dependency. Check the WAR for `WEB-INF/web.xml` and `META-INF/context.xml` and confirm the ZIP contains no external plugin context descriptor.

When adding tables, check the explicit `erase` list in `hmdm_install.sh` against Liquibase. `tests/deployment.sh` checks the generated SQL with a stub; verify a second install only against a disposable v7 database.

For deployment-order changes, cold-restart with the plugin WARs already installed and the non-ROOT core descriptor in the Host's `configBase`. Verify core deployment finishes before the plugins start.

For changes affecting built-in standalone plugins, assemble test WARs with Maven's `war:war` goal using each module's built frontend and standalone descriptor. Deploy them after a non-ROOT core starts, with `crossContext="true"` and `core.context.path` set to the core path. Omit the corresponding embedded JARs to avoid duplicate jobs. Check the initializer log, federation manifest, and an authenticated REST endpoint in each standalone context. Report cold-start deployment order separately; Tomcat may start a standalone context before a non-ROOT core is available.
