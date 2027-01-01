# Tenant isolation and database access

## Multi-Tenant Isolation & Authorization

### Scope every query, `JOIN`, and `DELETE` by `customerId` and device-group access

Never execute `DELETE`/`UPDATE`/`SELECT` by integer ID alone unless guarded by `AbstractDAO` (`getSingleRecord`/`updateById`) or explicit `AND customerId = #{customerId}` (including `AlertMapper.purgeRecords`, `MessageMapper.deleteMessage`, and every `LEFT JOIN` in `AlertMapper.xml`, `IconMapper`, `UserMapper.xml`, `PostgresDeviceLogMapper.xml`, and `PushScheduleMapper.xml`). Enforce `users.allDevicesAvailable = TRUE OR EXISTS (... userDeviceGroupsAccess ...)` consistently across device, `devicelog`, `messaging`, and `push` search/count queries, and never resolve org-admin users globally by blank email (`CustomerResource`).

### Validate all client-supplied foreign IDs at the DAO layer

Verify `fileId`, `deviceId`, `groupId`, `configurationId`, `applicationId`, `applicationVersionId`, `mainAppId`, and `contentAppId` belong to the current customer (or `common` / `customers.master` for apps) in batched DAO queries (`ConfigurationDAO`, `IconDAO`, `UserDAO`, `DeviceDAO`, `UploadedFileDAO`, `ApplicationDAO`) before persisting rules, schedules, configs, icons, user access lists, or devices — do not rely solely on REST-layer filtering. Keep multi-table DAO mutations (`UserDAO.insert`/`updateUserMainDetails`) `@Transactional`.

### Preserve out-of-scope groups for restricted users

When a restricted user (`!superAdmin && !allDevicesAvailable`) edits a multi-group device in `DeviceDAO.updateDevice`, validate that all groups belong to the device's customer, allow groups already attached to `dbDevice` to remain preserved, and do not re-insert preserved groups after `removeDeviceGroupsByDeviceId`.

### Async background listeners have no `SecurityContext`

Event listeners running on `BackgroundTaskRunnerService` (e.g., `CustomerCreatedEventListener`) execute without a user `SecurityContext`. Keep user-facing permission/ownership validation on REST/1-arg DAO entrypoints, not internal system overloads.

### Check MyBatis `resultMap` completeness

`UserMapper.findById` uses `userLite` (which omits `password`). Any flow verifying an existing password (such as `UserResource.updatePassword`) must load `userFull` (e.g., via `findByLoginOrEmail(sessionUser.getLogin())` verified against `sessionUser.getId()`).

## PostgreSQL, MyBatis, Query Performance & Transactions

For auth mutations, match ID/customer and expected credential/reset or enrollment
generation in conditional SQL, then inspect row counts/reload as appropriate.
Contact writes change name/email only; token initialization must not call password
SQL; MFA writes change only secret or acceptance. Preserve broad external methods
and MFA fields in the general updater. Administrative password writes clear
`passwordResetTime` atomically with token issuance. Emailed recovery issuance
matches the expected generation/email and admits `timestamp <= now - 60000`;
consumption requires the exact token and `timestamp > now - 86400000`, or an
explicit timestamp-less forced reset. Do not resurrect MFA/role/access snapshots.
Self-service password changes must match the full credential/reset generation
verified with the old password. A concurrent administrator reset wins; update
only password/token/reset fields, never the request's stale MFA enrollment.

Use MyBatis `affectData=true` and flushCache for signup `DELETE ... RETURNING` so
claim-only result statements commit. Do not wrap customer filesystem/events/mail
in a new transaction or restore a consumed signup token on failure. Exercise
actual mapper SQL with the opt-in disposable PostgreSQL fixture; fake stores and
SQL-binding tests do not establish real concurrent database behavior.

- Share identical result/count predicates. Deduplicate devices before pagination using the first alphabetic accessible matching group in both directions. Keep full group details for the page. Break ties with stable IDs, including equal timestamps in history and export queries.
- Load configuration applications and files for the page in batches. Order by case-insensitive application name, application ID and version ID; keep the selected version distinct from the latest.
- Bulk configuration assignments preserve partial completion. Check the shared configuration once, scope each write to the customer and accessible groups, and publish events and notifications after the write. Group-only edits must not overwrite device fields or inaccessible memberships. Lock the tenant's device row before reading the membership delta in a separate statement. Verify concurrent additions produce one membership and one notification target.
- For Device Log rule edits, page the union of old and new group and configuration targets in device ID order. Retain only explicit device IDs for deduplication. Check upload compatibility with both number-only and ID-aware providers.

## Missing plugin settings

Built-in Device Info and PostgreSQL Device Log initialize absent defaults at
authoritative DAO access, not solely from customer-created events (standalone
injectors have separate event buses). Device Info's unique-key insert must not
overwrite explicit collection opt-outs. PostgreSQL Device Log serializes missing
settings admission on the customer row in one transaction; flush MyBatis cache
before rechecking the winner. Copy retention and only portable global rules with
new IDs, no group/configuration/device scope, and destination/shared applications.
Keep existing empty rule lists and saved settings intact. Do not route trusted
initialization through authenticated rule-update methods or infer that this fixes
other standalone events. External providers retain their existing contracts.

## Take care with DB query performance at fleet scale

- Avoid N+1 query loops (batch lookups with `GROUP BY` / `ANY(?)` / `IN` queries instead of querying per row).
- Avoid unbounded fleet loads and unvalidated pagination (`pageSize`/`pageNum` must be bounded; avoid hydrating full device/JSON blobs when only IDs or counts are needed; consolidate repeated `COUNT` queries with conditional aggregation `FILTER (WHERE ...)`).
- Avoid multi-way Cartesian join explosions (e.g., splitting independent collections rather than joining 3+ one-to-many tables simultaneously on every request) and prefer indexed CTEs/joins over per-request `CREATE TEMP TABLE` (which causes PostgreSQL catalog bloat).
- Ensure hot filter/join/purge paths have matching composite indexes (`customerId`, timestamp/foreign keys) and use keyset pagination or bounded `fetchSize` cursors for large exports.

### PostgreSQL regex compatibility

For APK URL normalization use capture-group replacements (e.g., `regexp_replace(url, '(^|[^:])/{2,}', '\\1/', 'g')`) and add MyBatis SQL unit tests (`ApplicationMapperSqlTest`).

### SQL safety, MyBatis conventions & exports

- Use `SELECT EXISTS(...)` for access checks and count distinct authorized records when duplicate grants are possible. Use `LIMIT 1` only when any matching row is acceptable. For old numbers, IMEI, serial and case-insensitive device lookups, fetch up to two device IDs before joining groups. Reject ambiguous identities without enrolling a new device or delivering queued commands.
- Interactive searches use `PaginatedData.isValidPage` at the REST boundary (one-based page, 1–1,000 rows, signed integer offset). Keep export and internal batch sizes independent.
- Use bind parameters `#{...}` instead of `${...}` for integer IDs; null-guard `sortValue`/`sortDirection` with `'literal'.equals(var)` in MyBatis OGNL; verify filtered collections are non-empty before `<foreach>` inserts; avoid coupling core mappers (`AlertMapper`) to optional plugin tables (`plugin_devicelog_settings`).
- For CSV exports, set `fetchSize` on MyBatis `Cursor` queries (avoid O(N²) `OFFSET` loops), use `StandardCharsets.UTF_8`, flush `CSVWriter` without closing the servlet `OutputStream`, and sanitize formula prefixes consistently.

### Concurrent index migrations & Liquibase hygiene

Add PostgreSQL indexes on live tables using `runAlways="true"` and `runInTransaction="false"` with 3 steps (invalid-index cleanup, existing-definition guard, `CREATE INDEX CONCURRENTLY`) and explicit `<rollback>DROP INDEX CONCURRENTLY IF EXISTS ...</rollback>`. Never hardcode `VALUES (3, ...)` in `userRolePermissions` inserts (use `SELECT id, ... FROM userroles WHERE id IN (...)`), verify rollback table names (`permissions`, `settings`), and keep existing `logicalFilePath` and released `changeSet id` values immutable.

### Bulk insert batching

Chunk multi-row `INSERT`s (e.g., 500 rows/batch in `PostgresDeviceLogDAO`) so total bind parameters stay well below PostgreSQL's 65,535 limit.

### Idempotent filter preparation

Never keep prepending/appending `%` on repeated calls (`findAll` + `countAll` or export pagination loops).

### No disk I/O or remote network I/O inside `@Transactional`

Perform post-delete file cleanup (`ApplicationDAO.removeUnusedApks`) and blocking HTTP/MQTT calls outside DB transactions so rollbacks never orphan files and connection pools are not pinned.

## Check against the deployed schema

Shared application status comes from the owning `customers.master` flag. Keep tenant joins identical in result and count queries. Test local, shared and unrelated records. Validate submitted device group IDs in one customer-scoped query, preserving existing inaccessible memberships.

Keep each plugin's Liquibase SQL inside its own JAR so standalone deployments can load it. Test migration reruns and recovery from an invalid index.

## Asynchronous device identity and status

Use `DeviceMapper.xml`'s `reportStatus` for connectivity display, sorting and counts. Exercise both exact cutoffs and never-reported devices with PostgreSQL. Preserve distinct device counts under overlapping group grants, top-five configuration ordering, and zero-filled enrollment months across local time-zone changes.

Capture device and customer IDs when accepting uploads. Revalidate the pair during insertion because numbers can be reassigned. Publish device and configuration status events after transactional writes return for every operation that changes required apps, versions, or device-to-configuration bindings (`ConfigurationDAO.updateConfiguration` / `upgradeConfigurationApplication`, `DeviceDAO.insertDevice` / `updateDevice` / `updateDeviceConfiguration`, `ApplicationDAO` link and version mutations). Scope `mainAppId`/`contentAppId` rechecks to the affected configuration IDs (never customer-wide), notify devices for removed version assignments as well as submitted rows, bound startup scans and configuration reuse to one page, preserve first-match semantics for duplicate telemetry, and skip unchanged status writes.

For application assignments, test a repeated save, kiosk content replacement and removal, and conversion to a common app. A failed load must block saves. A failed save must preserve edits for retry. Check that the launcher column and dashboard both honor `skipVersionCheck`.

When testing queue rejection, hold the startup scan open and reject both device and configuration events. Verify that only one follow-up scan runs. Check `statusRefreshPending` against accessible devices, including restricted groups. A hidden dashboard should cancel pending refreshes.
