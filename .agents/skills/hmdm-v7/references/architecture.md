# Headwind MDM v7 architecture

### Target OS & Runtime stack

Ubuntu 24.04 LTS+ (Linux servers; macOS Bash 3.2+ for local dev), Java 25+ (`--release 25`), current Tomcat 11 (Servlet 6.1, WebSocket 2.2), Guice 7+, Jersey 3+ (HK2 bridge aligned to Jersey's HK2 minor), MyBatis 3.5+, PostgreSQL + Liquibase 4.33+, JJWT 0.13+, SLF4J 2+ + Logback 1.6+ (`log4j-to-slf4j`, `jcl-over-slf4j`), ActiveMQ Artemis 2+ + HiveMQ MQTT Client 1.3+, Angular 22 Native Federation (`@angular-architects/native-federation`).

Build-tool compatibility covers Maven 3.10 with JDK 25 and JDK 27. Declare annotation processors explicitly and keep each Maven plugin in one declaration per plugin list; group its executions there.

## Maven reactor modules (`pom.xml`)

- `common/` — shared domain models, DAOs, MyBatis mappers, Guice modules, auth/session/security filters, utilities.
- `jwt/` — JJWT `TokenProvider`, `JWTFilter`, `JWTAuthResource`.
- `notification/` — `PushService`, MQTT (`PushSenderMqtt`, `MqttThrottledSender`, `NotificationMqttTaskModule`, `DeviceMqttUrl`), HTTP/long-polling (`PushSenderPolling`, `LongPollingServlet`, `NotificationResource`).
- `ui-library/` — builds shared Angular `hmdm-ui-kit` library (`server/src/main/web/projects/hmdm-ui-kit`).
- `plugins/{audit,deviceinfo,devicelog,messaging,push}/` — default built-in plugins supporting both embedded JAR (in `server` WAR) and standalone WAR (`AbstractPluginInitializer`). `plugins/xtra/` (“More plugins”) is opt-in through `-Pmore-plugins`, which adds both its reactor module and server runtime dependency; release builds explicitly disable it. Built-in TOTP MFA lives in the core server, not xtra or an external plugin.
- `server/` — main WAR (`server/target/launcher.war`) + Angular core app (`server/src/main/web/projects/core`).
- `plugin-dev/` — plugin scaffolding templates and license keygen.

### Packaging split

Most runtime dependencies are `provided` and copied to `target/shared-libs/` (deployed into `$TOMCAT_HOME/lib/`). `server/target/launcher.war` stays thin and bundles internal modules, plugins, and `guice-servlet` (which **must remain per-WAR** so each WAR owns its own Guice filter pipeline).

### External binary artifacts

`com.hmdm.plugin:platform` (`0.1.0+`) and commercial plugins (e.g., `twofactor`, `photo`, `devicelocations`, `openvpn`, `knox`, `urlfilter`, `apuppet`) live outside this repo and compile against `common/` and `notification/`. Never break their binary or behavioral contracts without verification.

## Source layout

In each Java module, start in `src/main/java`. Trace requests from `rest/*Resource.java` and `rest/json` through `persistence/*DAO.java` to the MyBatis mapper and its XML. Check bindings in `guice/module`, migrations in `src/main/resources/liquibase` and tests in `src/test/java`. Angular projects live under `src/main/web/projects`. Inspect generated artifacts for packaging checks. Edit the source that produces them.

### Keep binary-compatibility shims

Retain `@Deprecated LiquibaseJARResourceAccessor` (used by `platform`) and `@Deprecated default ApplicationMapper.isApplicationVersionUsedInConfigurations(Integer)` until external plugins drop them.

The external `com.hmdm.plugin:platform:0.1.0` JAR is declared in `server/pom.xml`. Its compiled `PluginPlatformLiquibaseResourceAccessor.openStreams` instantiates `com.hmdm.guice.LiquibaseJARResourceAccessor`. Run `PluginIndexMigrationTest` when changing resource loading and verify the packaged dependency before retiring the shim.

## Keep `target/shared-libs/` and standalone plugin WARs clean

- The plugin parent manages frontend execution and embedded resource copying. Compare embedded manifests and standalone WARs after changing it. Keep the Jakarta Mail API and its Angus provider together; verify SMTP provider resolution from the deployed classpath.

- Exclude `jakarta.servlet`, `jakarta.websocket` (provided by Tomcat), compile-only `org.projectlombok` and static-analysis annotation JARs (`jsr305`, `jspecify`), legacy `javax.xml.bind:jaxb-api`, and `commons-logging` (replaced by `jcl-over-slf4j`).
- Keep Commons Collections 3.2.2 alongside Collections 4 while Artemis and BeanUtils depend on the older namespace. Check the packaged classpath independently of Maven's test classpath.
- Use Jakarta EE 10 `jakarta.mail:jakarta.mail-api` (`2.1+`) + `org.eclipse.angus:angus-mail` (`2.0+`) (never mix Jakarta EE 9 `com.sun.mail:jakarta.mail` with `jakarta.activation-api:2.1+`).
- Keep `guice-bridge` aligned to Jersey's HK2 minor version and keep `opencsv` `provided` in `plugins/deviceinfo/pom.xml` aligned with Liquibase's version.
- Pin a single `node.version`, `pnpm.version`, and centralize Maven plugin versions in root `<pluginManagement>` across the reactor (never run unpinned `npm install -g pnpm`). Keep `unboundid-ldapsdk` and `javax.inject` in `provided` shared-libs until external commercial plugins drop them.
- Keep standalone plugin WARs functional and consistent: verify each plugin's `web.xml` references its own `Application` and `Initializer` classes, uses the Jakarta Servlet 6.1 schema, registers `PanelUIIPFilter` ahead of `SpaFilter`, wires all persistence/REST/scheduler Guice modules, and keeps its Liquibase SQL self-contained inside the plugin JAR. Avoid hardcoding `context.getContext("/")` when supporting non-ROOT core context paths.
