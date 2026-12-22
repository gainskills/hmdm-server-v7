# Java security, sessions and device APIs

## Security, Lifecycle & Configuration

### Resolve optional Tomcat parameters safely

Use `StringUtil.resolveParameter(value, fallback)` whenever a `context.xml` parameter might remain an unexpanded `${...}` placeholder (e.g., `jwt.secretkey`, `jwt.validity`, `rebranding.logo`, `send.stats`, `logback.config`).

### File path containment

Use `FileUtil.resolveDownloadFile(root, relativePath)` (canonical real-path containment + symlink rejection) for downloads/deletions and `FileUtil.isUploadedTmpFile(path, tmpDir)` for uploaded temp files. Normalize leading `/` from stored DB `filePath` values before resolving.

### Outbound HTTP / SSRF safety

Never download client-supplied URLs without verifying them against an authoritative source (in `UpdateResource`, lazily load and expand `WEB_SUFFIX`/`LAUNCHER_SUFFIX` from `UpdateSettings.MANIFEST_URL`), restrict schemes to `http`/`https`, enforce timeouts, check HTTP `200`, and strip `Authorization` on cross-origin redirects.

### WebSocket & cookie hardening

Validate `Origin` against `base.url` in `AlertWebsocketEndpoint.Configurator.checkOrigin`. Set `HttpOnly`, `SameSite=Lax`, and `Secure` (honoring `X-Forwarded-Proto: https`) on `hsid` cookies; prevent session fixation and evict expired entries from `DbSessionProvider.sessions` during `collectGarbage()`.

### Fail-closed crypto & zero secret logging

`CryptoUtil.checkRequestSignature` must use constant-time `MessageDigest.isEqual` and return `false` on exceptions. Never log plaintext passwords, expected signatures, or unparseable payloads of password-bearing endpoints (`AuditFilter`/`ResourceAuditor`).

### Clean executor & WAR shutdown

Route background work through `BackgroundTaskRunnerService` (which wraps runnables in `try/catch(Throwable)` so scheduled jobs never silently die and shuts down executors on WAR destroy). Extend `AbstractPluginInitializer` for standalone plugin WARs.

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
