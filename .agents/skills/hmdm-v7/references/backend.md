# Java security, sessions and device APIs

## Security, Lifecycle & Configuration

### Resolve optional Tomcat parameters safely & keep config templates in sync

Use `StringUtil.resolveParameter(value, fallback)` consistently across **all** optional `context.xml` parameters (including numeric parameters in `ConfigureModule` and `NotificationMqttConfigModule`, `smtp.*`, `customer.signup.*`, `internal.*`, `jwt.*`, `rebranding.*`, `send.stats`, `logback.config`) so unexpanded `${...}` placeholders never throw `NumberFormatException` or reach runtime services. Keep `server/conf/context.xml`, `server/build.properties.example`, and `install/context_template.xml` in sync and remove dead v5 parameters (`swagger.host`, `swagger.base.path`).

### File path containment & resource cleanup

Use `FileUtil.resolveDownloadFile(root, relativePath)` (canonical real-path containment + symlink rejection) for downloads, moves, and deletions (`FileUtil.moveFile`/`deleteFile`) and `FileUtil.isUploadedTmpFile(path, tmpDir)` for uploaded temp files. Normalize leading `/` from stored DB `filePath` values, guard null/external `filePath` transitions, and always close streams/ZIPs/HTTP clients (`AlertService`) and delete temporary files in `try`-with-resources / `finally` blocks.

### Outbound HTTP / SSRF safety & timeouts

Never download client-supplied URLs inside `@Transactional` or without verifying them against an authoritative source (in `UpdateResource`, lazily load and expand `WEB_SUFFIX`/`LAUNCHER_SUFFIX` from `UpdateSettings.MANIFEST_URL`), restrict schemes to `http`/`https`, block loopback/link-local/private IP targets (including across redirects), enforce connect/read timeouts and body size limits (also set SMTP timeouts in `EmailService` and HTTP timeouts in `FileUtil.downloadTextFile`), check HTTP `200`, and strip `Authorization` on cross-origin redirects.

### WebSocket & cookie hardening

Validate `Origin` against `base.url` in `AlertWebsocketEndpoint.Configurator.checkOrigin`; this is separate from REST CORS. `ApiOriginFilter` reads `cors.allowed.origins` once: missing, blank or one unresolved placeholder keeps legacy `*`. Explicit lists require complete HTTP(S) origins and reject unresolved entries. Bind it eagerly so validation precedes the installer's startup-success signal, not just servlet filter initialization. Preserve `Vary: Origin` on allowed and denied restrictive responses; do not enable credentialed CORS. Map HSTS once in core `web.xml` before PanelUIIPFilter and Guice. Process public/private preflight after IP restrictions and before authentication. Other paths retain downstream OPTIONS policies. Verify `ApiOriginFilterTest`, `ApiOriginPipelineTest` and the CORS startup case in `InitializerShutdownTest` when changing initialization/filter ordering. Do not assume the core filter covers standalone WARs or use CORS as authentication/CSRF protection. Docker uses the existing Tomcat environment property source; see [deployment configuration](../../../../install/README.md#runtime-mfa-key-ui-allowlist-and-cors).

In `AlertWebsocketEndpoint.broadcast`, isolate per-session errors in `try/catch`, serialize async writes per session, bound the pending queue, mark the consumer thread daemon, and close open sessions in `stop()`. Set `HttpOnly`, `SameSite=Lax`, and `Secure` (honoring `X-Forwarded-Proto: https`) on `hsid` cookies; prevent session fixation and evict expired entries from `DbSessionProvider.sessions` during `collectGarbage()`.

### Fail-closed crypto, audit safety & zero secret logging

- Log JWT rejection categories without parser exceptions. Keep command bodies, message text and free-text searches out of diagnostic `toString()` methods. Verify MQTT and polling copies still carry the intended payload and keep explicit audit redaction separate.

- `CryptoUtil.checkRequestSignature` must use constant-time `MessageDigest.isEqual` and return `false` on exceptions; `RsaKeyService` should use 2048-bit+ keys with `0600` private-key permissions and synchronized initialization.
- Never log plaintext passwords, Wi-Fi provisioning passwords (`QRCodeResource`), expected signatures, or unparseable payloads of password-bearing endpoints. Use SLF4J consistently (no raw `e.printStackTrace()` or `System.out.println`).
- In `AuditFilter`/`ResourceAuditor`, redact all secret keys (`password`, `newPassword`, `oldPassword`, `confirm`, `wifiPassword`, `twoFactorSecret`, `authToken`, `passwordResetToken`), cap captured request/response body bytes to prevent heap OOM, and fall back to `SecurityContext.get().getCurrentUser()` when no cookie session exists so JWT mutations retain actor and `customerId`.
- Keep `AuditLogRecord.toLogString()` single-line (escaping `\r`/`\n`) with `errorCode` placed **before** `payload` so `fail2ban` filters match `ipAddress='<HOST>', action='...', errorCode='[12]'` reliably without log injection. Built-in `TwoFactorResource` logs failed 2FA verifications to `AuditLogger` in the same format (without logging TOTP codes) and supports optional AES-256-GCM encryption of `users.twoFactorSecret` via `twofactor.encryption.key`.

### Consistent REST error handling, auth & lifecycle

- Return `Response.PERMISSION_DENIED()` on `SecurityException` (never swallow it into `Response.INTERNAL_ERROR()` or `error.duplicate.login`), and guard deleted users (`dbUser == null`) in `AuthFilter`.
- Remember `AbstractDAO.getSingleRecord` enforces strict `customerId` equality without `isSuperAdmin()`, unlike `AbstractDAO.updateRecord`; SuperAdmin cross-customer flows (such as `UserResource.updateUser`) must load existing records with an explicit SuperAdmin check.
- Route background work through `BackgroundTaskRunnerService` (which wraps runnables in `try/catch(Throwable)` so scheduled jobs never silently die and shuts down executors on WAR destroy). Avoid unused `ExecutorService` fields or unclosed temporary `PooledDataSource`s. Extend `AbstractPluginInitializer` for standalone plugin WARs.

## Session and authentication compatibility

Core contact edits use `UserDAO.updateContactDetails`; never persist a loaded
security snapshot just to change contact fields. Browser/JWT login and both
impersonations use `UnsecureDAO.ensureAuthToken` to initialize authToken only,
reject changed credentials/reset state, and reload the winning token. Prepare
impersonation targets before invalidating the administrator's session.

Built-in MFA initialization/acceptance use conditional enrollment-only SQL and
reload the current generation. A reset/replacement wins over an in-flight QR or
verification. Require a still-valid matching pending session before elevation.
Native providers return fresh wrappers: compare the underlying servlet session
identity, not native wrapper references; still reject invalidated/replaced sessions.
Serialize each account with fixed striped locks; hold the map lock only for
bounded admission/accounting, never DB/TOTP/session work. Retain five failures
for the original 300,000-ms window, expire at its exact boundary, and reject new
admissions at 10,000 entries without evicting restrictions or in-flight reserves.
This state is single-process, not restart-persistent. Keep codes/secrets out of
diagnostics and preserve the threshold audit event.

Password reset settings and consumption share the DAO lifetime rule: timestamps
expire at exactly 24 hours regardless of forced-reset flag; timestamp-less
tokens require that flag. Consumption must win its conditional update before
updating a same-user session; never copy identity into another user's session.
Recovery issuance wins a 60-second conditional cooldown before synchronous SMTP
outside transactions. Signup canonicalizes with trim/Locale.ROOT, claims the
exact token once before creation, rechecks canonical email availability and
never restores the claim after creation failure. Keep general/plugin methods,
MFA GET endpoints and headless JWT behavior intact.

### `UserMapper.updateUserMainDetails` must keep `twoFactorSecret=#{twoFactorSecret}`

`UnsecureDAO.updateUserUnsecure(User)` calls `updateUserMainDetails` and is the non-password persistence path used by the external `twofactor` plugin during 2FA enrollment. Protect `twoFactorSecret`/`twoFactorAccepted` from `WRITE_ONLY` client wipes at the REST layer (`UserResource.updateUser`), not by dropping the column from `UserMapper`.

### Keep `SerializationUtil` filter compatible

`DbSession` serializes `User` (including role permissions, groups, and configurations). Keep `ObjectInputFilter` allowing `com.hmdm.persistence.domain.*`, `com.hmdm.rest.json.*`, `com.hmdm.plugins.**`, `java.lang.*`, `java.util.*` with sufficient limits (`maxrefs=20000;maxarray=10000`).

### `JWTAuthResource` (`/rest/public/jwt/login`)

Intentionally does not enforce TOTP 2FA so headless API automation works (`#30113`); preserving this is a user-confirmed compatibility requirement. Keep the POST path, existing JSON `login`/MD5-digest `password`, JSON `id_token` response, `Authorization: Bearer` support and current expiry/revocation semantics. Bearer-only API calls must not depend on browser cookies or future browser-CSRF tokens. Use fresh database user permissions/tenant identity; preserve forced-reset restrictions. Browser MFA does not protect password-only API login: document the limitation, not a claimed fix. Any later password-storage migration must retain wire compatibility unless separately approved. Run `JWTAuthResourceTest` and `TokenProviderTest` for login format, no-TOTP behavior, bearer/session filter integration, current identity, invalid/expired/revoked credentials and context cleanup.

## Android launcher compatibility

### `DownloadFilesServlet` legacy `/files//name` support

Verify `X-Request-Signature` against the original decoded `path`, then strip a single leading `/` into `relativePath` **before** calling `applicationDAO.isMainApp("%/" + escapedLikePath)` and `FileUtil.resolveDownloadFile(...)`. Always fail closed on exceptions and never log expected valid signatures.

### `SyncResource` `/public/sync/info` and `DeviceLogPublicResource`

Existing deployed Android launchers may omit `X-Request-Signature` on `/public/sync/info` and Device Log public routes (`/plugins/devicelog/log/{rules,list}/{deviceNumber}` and `/public/plugin-devicelog/{rules,list}/{deviceNumber}`). When `secure.enrollment=1`, verify `SHA1(hash.secret + deviceNumber)` if `X-Request-Signature` is present (rejecting mismatches with `PERMISSION_DENIED`) and block unsigned on-demand device creation on `/public/sync/info`, without breaking telemetry/logging from already-enrolled unsigned devices. Return JSON `status=OK` on successful reports and log uploads. Empty responses leave logs queued. Verify external Device Reset acknowledgements separately. **TODO (next version):** reject missing `X-Request-Signature` when `secure.enrollment=1` on both `SyncResource.updateDeviceInfo` and `DeviceLogPublicResource` after deployed launchers are upgraded.

### `MessagingPublicResource`

`GET /public/plugin-messaging/status/{id}/{status}` is called by deployed Android agents; preserve wire compatibility when hardening.

## Background workload limits

Keep the shared executor bounded. Check the rejection path before acknowledging an upload. Reserve inline fallback (submitWrite) for finite database writes with a captured actor and customer. Never run MQTT loops or arbitrary event listeners in the request thread. Test saturation and shutdown.

Use `SecurityContext.callAs` for synchronous application code that needs a temporary user. Its Java 25 scoped binding restores the previous context on return or exception. Keep `init`, `get`, and `release` behavior for external plugin code; do not wrap extension callbacks in a binding that would hide their legacy context changes. Pass actor and tenant explicitly across asynchronous boundaries. Avoid preview APIs in WARs. Profile latency and database waits before changing Tomcat's request executor.
