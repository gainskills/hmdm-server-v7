# Java security, sessions and device APIs

## Security, Lifecycle & Configuration

### Resolve optional Tomcat parameters safely & keep config templates in sync

Use `StringUtil.resolveParameter(value, fallback)` consistently across **all** optional `context.xml` parameters (including numeric parameters in `ConfigureModule` and `NotificationMqttConfigModule`, `smtp.*`, `customer.signup.*`, `internal.*`, `jwt.*`, `rebranding.*`, `send.stats`, `logback.config`) so unexpanded `${...}` placeholders never throw `NumberFormatException` or reach runtime services. Keep `server/conf/context.xml`, `server/build.properties.example`, and `install/context_template.xml` in sync and remove dead v5 parameters (`swagger.host`, `swagger.base.path`).

### File path containment & resource cleanup

Use `FileUtil.resolveDownloadFile(root, relativePath)` (canonical real-path containment + symlink rejection) for downloads, moves, and deletions (`FileUtil.moveFile`/`deleteFile`) and `FileUtil.isUploadedTmpFile(path, tmpDir)` for uploaded temp files. Normalize leading `/` from stored DB `filePath` values, guard null/external `filePath` transitions, and always close streams/ZIPs/HTTP clients (`AlertService`) and delete temporary files in `try`-with-resources / `finally` blocks.

### Outbound HTTP / SSRF safety & timeouts

Never download client-supplied URLs inside `@Transactional` or without verifying them against an authoritative source (in `UpdateResource`, lazily load and expand `WEB_SUFFIX`/`LAUNCHER_SUFFIX` from `UpdateSettings.MANIFEST_URL`), restrict schemes to `http`/`https`, block loopback/link-local/private IP targets (including across redirects), enforce connect/read timeouts and body size limits (also set SMTP timeouts in `EmailService` and HTTP timeouts in `FileUtil.downloadTextFile`), check HTTP `200`, and strip `Authorization` on cross-origin redirects.

### WebSocket & cookie hardening

Validate `Origin` against `base.url` in `AlertWebsocketEndpoint.Configurator.checkOrigin`. In `AlertWebsocketEndpoint.broadcast`, isolate per-session errors in `try/catch`, serialize async writes per session, bound the pending queue, mark the consumer thread daemon, and close open sessions in `stop()`. Set `HttpOnly`, `SameSite=Lax`, and `Secure` (honoring `X-Forwarded-Proto: https`) on `hsid` cookies; prevent session fixation and evict expired entries from `DbSessionProvider.sessions` during `collectGarbage()`.

### Fail-closed crypto, audit safety & zero secret logging

- `CryptoUtil.checkRequestSignature` must use constant-time `MessageDigest.isEqual` and return `false` on exceptions; `RsaKeyService` should use 2048-bit+ keys with `0600` private-key permissions and synchronized initialization.
- Never log plaintext passwords, Wi-Fi provisioning passwords (`QRCodeResource`), expected signatures, or unparseable payloads of password-bearing endpoints. Use SLF4J consistently (no raw `e.printStackTrace()` or `System.out.println`).
- In `AuditFilter`/`ResourceAuditor`, redact all secret keys (`password`, `newPassword`, `oldPassword`, `confirm`, `wifiPassword`, `twoFactorSecret`, `authToken`, `passwordResetToken`), cap captured request/response body bytes to prevent heap OOM, and fall back to `SecurityContext.get().getCurrentUser()` when no cookie session exists so JWT mutations retain actor and `customerId`.

### Consistent REST error handling, auth & lifecycle

- Return `Response.PERMISSION_DENIED()` on `SecurityException` (never swallow it into `Response.INTERNAL_ERROR()` or `error.duplicate.login`), and guard deleted users (`dbUser == null`) in `AuthFilter`.
- Remember `AbstractDAO.getSingleRecord` enforces strict `customerId` equality without `isSuperAdmin()`, unlike `AbstractDAO.updateRecord`; SuperAdmin cross-customer flows (such as `UserResource.updateUser`) must load existing records with an explicit SuperAdmin check.
- Route background work through `BackgroundTaskRunnerService` (which wraps runnables in `try/catch(Throwable)` so scheduled jobs never silently die and shuts down executors on WAR destroy). Avoid unused `ExecutorService` fields or unclosed temporary `PooledDataSource`s. Extend `AbstractPluginInitializer` for standalone plugin WARs.

## Session and authentication compatibility

### `UserMapper.updateUserMainDetails` must keep `twoFactorSecret=#{twoFactorSecret}`

`UnsecureDAO.updateUserUnsecure(User)` calls `updateUserMainDetails` and is the non-password persistence path used by the external `twofactor` plugin during 2FA enrollment. Protect `twoFactorSecret`/`twoFactorAccepted` from `WRITE_ONLY` client wipes at the REST layer (`UserResource.updateUser`), not by dropping the column from `UserMapper`.

### Keep `SerializationUtil` filter compatible

`DbSession` serializes `User` (including role permissions, groups, and configurations). Keep `ObjectInputFilter` allowing `com.hmdm.persistence.domain.*`, `com.hmdm.rest.json.*`, `com.hmdm.plugins.**`, `java.lang.*`, `java.util.*` with sufficient limits (`maxrefs=20000;maxarray=10000`).

### `JWTAuthResource` (`/rest/public/jwt/login`)

Intentionally does not enforce TOTP 2FA so headless API automation works (`#30113`). Do not re-add mandatory TOTP checks without an explicit product decision.

## Android launcher compatibility

### `DownloadFilesServlet` legacy `/files//name` support

Verify `X-Request-Signature` against the original decoded `path`, then strip a single leading `/` into `relativePath` **before** calling `applicationDAO.isMainApp("%/" + escapedLikePath)` and `FileUtil.resolveDownloadFile(...)`. Always fail closed on exceptions and never log expected valid signatures.

### `SyncResource` `/public/sync/info`

Existing deployed Android launchers may omit `X-Request-Signature` on `/public/sync/info`. When `secure.enrollment=1`, verify the signature if present and block unsigned on-demand device creation, without breaking telemetry from already-enrolled devices.

### `MessagingPublicResource`

`GET /public/plugin-messaging/status/{id}/{status}` is called by deployed Android agents; preserve wire compatibility when hardening.

## Background workload limits

Keep the shared executor bounded. Check the rejection path before acknowledging an upload. Reserve inline fallback (submitWrite) for finite database writes with a captured actor and customer. Never run MQTT loops or arbitrary event listeners in the request thread. Test saturation and shutdown.

Use `SecurityContext.callAs` for synchronous application code that needs a temporary user. Its Java 25 scoped binding restores the previous context on return or exception. Keep `init`, `get`, and `release` behavior for external plugin code; do not wrap extension callbacks in a binding that would hide their legacy context changes. Pass actor and tenant explicitly across asynchronous boundaries. Avoid preview APIs in WARs. Profile latency and database waits before changing Tomcat's request executor.
