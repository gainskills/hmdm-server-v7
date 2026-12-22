# Tenant isolation and database access

## Multi-Tenant Isolation & Authorization

### Scope every query, `JOIN`, and `DELETE` by `customerId`

Never execute `DELETE`/`UPDATE`/`SELECT` by integer ID alone unless guarded by `AbstractDAO` (`getSingleRecord`/`updateById`) or explicit `AND customerId = #{customerId}` (including `AlertMapper.purgeRecords`, `MessageMapper.deleteMessage`, and `LEFT JOIN`s in `PostgresDeviceLogMapper.xml` and `PushScheduleMapper.xml`).

### Validate all client-supplied foreign IDs

Verify `deviceId`, `groupId`, `configurationId`, and `applicationId` belong to the current customer (or `common` for apps) before persisting rules, schedules, or devices.

### Preserve out-of-scope groups for restricted users

When a restricted user (`!superAdmin && !allDevicesAvailable`) edits a multi-group device in `DeviceDAO.updateDevice`, validate that all groups belong to the device's customer, allow groups already attached to `dbDevice` to remain preserved, and do not re-insert preserved groups after `removeDeviceGroupsByDeviceId`.

### Async background listeners have no `SecurityContext`

Event listeners running on `BackgroundTaskRunnerService` (e.g., `CustomerCreatedEventListener`) execute without a user `SecurityContext`. Keep user-facing permission/ownership validation on REST/1-arg DAO entrypoints, not internal system overloads.

### Check MyBatis `resultMap` completeness

`UserMapper.findById` uses `userLite` (which omits `password`). Any flow verifying an existing password (such as `UserResource.updatePassword`) must load `userFull` (e.g., via `findByLoginOrEmail(sessionUser.getLogin())` verified against `sessionUser.getId()`).

## PostgreSQL, MyBatis, Query Performance & Transactions

## Take care with DB query performance at fleet scale

- Avoid N+1 query loops (batch lookups with `GROUP BY` / `ANY(?)` / `IN` queries instead of querying per row).
- Avoid unbounded fleet loads and unvalidated pagination (`pageSize`/`pageNum` must be bounded; avoid hydrating full device/JSON blobs when only IDs or counts are needed; consolidate repeated `COUNT` queries with conditional aggregation `FILTER (WHERE ...)`).
- Avoid multi-way Cartesian join explosions (e.g., splitting independent collections rather than joining 3+ one-to-many tables simultaneously on every request) and prefer indexed CTEs/joins over per-request `CREATE TEMP TABLE` (which causes PostgreSQL catalog bloat).
- Ensure hot filter/join/purge paths have matching composite indexes (`customerId`, timestamp/foreign keys) and use keyset pagination or bounded `fetchSize` cursors for large exports.

### PostgreSQL regex compatibility

For APK URL normalization use capture-group replacements (e.g., `regexp_replace(url, '(^|[^:])/{2,}', '\\1/', 'g')`) and add MyBatis SQL unit tests (`ApplicationMapperSqlTest`).

### Concurrent index migrations

Add PostgreSQL indexes on live tables using `runAlways="true"` and `runInTransaction="false"` with 3 steps (invalid-index cleanup, existing-definition guard, `CREATE INDEX CONCURRENTLY`) and explicit `<rollback>DROP INDEX CONCURRENTLY IF EXISTS ...</rollback>`.

### Bulk insert batching

Chunk multi-row `INSERT`s (e.g., 500 rows/batch in `PostgresDeviceLogDAO`) so total bind parameters stay well below PostgreSQL's 65,535 limit.

### Idempotent filter preparation

Never keep prepending/appending `%` on repeated calls (`findAll` + `countAll` or export pagination loops).

### No disk I/O or remote network I/O inside `@Transactional`

Perform post-delete file cleanup (`ApplicationDAO.removeUnusedApks`) and blocking HTTP/MQTT calls outside DB transactions so rollbacks never orphan files and connection pools are not pinned.

## Check against the deployed schema

Shared application status comes from the owning `customers.master` flag. Keep tenant joins identical in result and count queries. Test local, shared and unrelated records. Validate submitted device group IDs in one customer-scoped query, preserving existing inaccessible memberships.

Keep each plugin's Liquibase SQL inside its own JAR so standalone deployments can load it. Test migration reruns and recovery from an invalid index.
