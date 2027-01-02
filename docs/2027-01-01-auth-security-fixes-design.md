# Authentication security and integration fixes

This design targets a single backend instance. For rollout, see
[MFA enrollment](../install/README.md#enable-mfa-for-existing-users) and
[password recovery and signup](../README.md#password-recovery-and-signup-links).

## Approaches

1. **Targeted repair of existing flows — approved.** Use narrow, conditional persistence operations for sensitive mutations, repair the existing bounded in-process MFA limiter, and correct the current Angular auth state/forms. Reuse established services, response envelopes and tests. This addresses the demonstrated defects with the smallest compatibility surface.
2. **Distributed enforcement — not selected for the present deployment.** Persist MFA retry state in a shared store. Appropriate for multiple backend instances, but unnecessary infrastructure/schema work for the confirmed single-instance scope. Revisit before horizontal scaling.
3. **Authentication framework/password protocol replacement — deferred.** This would require a separate credential migration and external-client/plugin compatibility project. It is not necessary to fix the reviewed races and UI defects, and conflicts with the request to avoid broad redesign.

The user confirmed the single-instance deployment constraint, explicitly chose sign-out after a cross-account email reset, and subsequently approved this design.

## Goals

- Enforce MFA failures across sessions for the same account on this instance.
- Prevent profile, MFA and token-initialization writes from restoring stale security/credential state.
- Make recovery token lifetime and consumption consistent and single-use.
- Prevent repeated recovery issuance and signup-token reuse.
- Handle malformed login input uniformly.
- Make frontend identity transitions, MFA expiry, error feedback and password forms coherent.
- Preserve tenant/permission checks, external public methods and intentional API exceptions.

## Constraints and non-goals

- Preserve all existing staged/unstaged changes. Do not stage, commit, deploy, install tools, change a live database/firewall, or upload dependency inventories without permission.
- Keep Java 25 release target, Maven 3.10, Tomcat 11, Angular 22 and the existing module/dependency layout.
- Keep headless JWT login without mandatory TOTP. Do not change login/password-mutation encoding or existing password storage formats.
- Keep optional MFA secret encryption, plaintext compatibility and original encryption-key requirements. Do not reconstruct or migrate enrollments implicitly.
- Preserve `UnsecureDAO.updateUserUnsecure`, general password setters and existing mapper methods for external plugins. Add focused internal operations where necessary rather than weakening the shared contracts or removing MFA columns from general updates.
- Preserve current REST paths, HTTP/application response envelopes, tenant checks, and non-ROOT/standalone plugin routing. Do not remove GET MFA compatibility in this change.
- No new general auth framework, generic rate-limit subsystem, background-mail executor, speculative abstractions, broad refactoring or dependency churn.
- Multi-instance/restart-persistent MFA retry enforcement, password-KDF migration, strict SMTP transport policy and removal of legacy GET verification are deferred and must remain documented limitations.

## Backend design

### 1. Single-instance MFA admission

- Keep the existing constants: five failed verifications in a five-minute window, tracked per account, not per browser session.
- Retain the restriction after the fifth failure and invalidate the current pending session as today. A new login or another pending session must not reset the account window.
- Enforce admission before verification. Serialize the admission/verification/failure transition for an account so simultaneous requests cannot all pass the threshold check.
- A blocked account remains blocked until the original window expires. A valid code submitted during that blocked window does not bypass the restriction. After expiry, a fresh attempt can succeed.
- Keep retry state at or below the existing 10,000-account limit. Remove expired entries; do not evict an unexpired blocked account merely to admit a new account. At capacity, reject admission safely and document the temporary degraded behavior rather than creating an unbounded cache.
- Reuse the current resource/state ownership. No new scheduler or persistence is needed. Choose the smallest synchronization consistent with bounded, short operations; do not hold a global state lock across database access, QR generation or other I/O.
- Keep invalid-code responses generic and codes/secrets out of logs. Use a localized cooldown message for blocked attempts without changing the response envelope. Ensure that session invalidation and frontend recovery work together.
- The retry cache resets on process restart and is not shared with another backend. Document this explicitly; changing deployment topology requires revisiting the design.

### 2. Narrow security-sensitive mutations

**Profile contact details:** change only name/email through an ownership-validated DAO operation. Do not persist role, memberships, authentication data, reset flags or MFA state from the previously loaded profile snapshot. Preserve administrative full updates and external plugin methods.

**MFA enrollment initialization:** conditionally initialize a secret only while the current account is unaccepted, has no enrollment, and its authentication generation still matches the request. If another request wins, reload the winning enrollment rather than returning an independently generated losing QR. Do not overwrite unrelated fields. If credentials/enrollment change, fail without exporting a stale secret.

**MFA acceptance:** conditionally mark only the still-current enrollment as accepted, matching the expected secret and authentication generation. Before clearing the pending session, confirm the database mutation/state is still current. Reject changes superseded by an administrative password/enrollment reset. Preserve a concurrently accepted identical enrollment without restoring unrelated fields.

**Missing auth-token initialization:** use one shared, focused DAO path for browser login, JWT login and both user/customer impersonation. Atomically initialize only a missing/empty token while matching the credential/reset state authenticated or authorized by that operation. Reload an existing winning token; do not reuse password-update SQL. Fail a stale credential state rather than minting a session/JWT for it. Prepare the target successfully before invalidating the administrator's session. Preserve forced-reset restrictions.

Keep authoritative ownership/conditional checks in the DAO/SQL boundary. REST checks remain only where they express the endpoint's permission contract; do not add repeated identical validation layers.

### 3. Password recovery lifetime, issuance and consumption

Use the existing `passwordResetTime` to distinguish email issuance from administrator-required reset; no schema migration is proposed.

- Timestamp present: the token has a 24-hour lifetime regardless of `passwordReset` flag. A missing timestamp is allowed only for an administrator-required reset, not ordinary email recovery.
- New core administrator-reset issuance explicitly clears stale recovery timestamps in the same write that issues its reset token. New administrator-required reset links remain non-expiring until consumed/replaced, matching the established contract.
- **Approved compatibility tradeoff:** an existing administrator-reset token carrying an old recovery timestamp is indistinguishable from an emailed token. It will follow timestamp-based expiry and may need reissuing. Do not silently exempt these ambiguous tokens indefinitely or perform a bulk database cleanup.
- Check the same lifetime rule for settings lookup and token consumption. Reject empty/missing tokens at the authoritative boundary where necessary.
- Consume a token with a recovery-specific conditional update matching its expected token and validity state. Require exactly one winning row. Concurrent consumers, or a token replaced by a new recovery/admin operation, cannot both report success.
- On a winning consumption, update the password/auth token/reset fields together. Update a same-user browser session only after that success; never copy the reset account's token or identity into another user's session. Preserve the reset endpoint's established same-user surviving-session behavior. For the user-confirmed cross-account browser journey, explicitly end the other account's session through the existing logout endpoint after reset success, as described below.
- Apply a one-minute per-account recovery issuance cooldown, following the existing signup resend convention. Admit issuance atomically before replacing the token or sending mail; rejected/suppressed requests retain the same generic public response. A losing issuance cannot send a newly generated token that was not persisted.
- Keep existing SMTP timeouts and synchronous delivery in this scope. No mail in a database transaction. A failed send does not justify an automatic resend loop or unbounded background queue.

### 4. Signup normalization and single-use token

- Normalize email once with trimming and locale-independent lowercasing before lookups/storage; use that canonical value consistently through verification and completion.
- Recheck canonical account/email availability at completion, not only when email was first verified.
- Atomically consume the exact pending token/record and require one winning consumer before creating the account. Do not delete by a differently normalized email, and do not hold a new broad database transaction across the existing filesystem, plugin-event or mail work.
- **Approved failure behavior:** once claimed, the token is not restored for an automatic retry after a later creation failure. The user requests a fresh verification link; report the failure accurately and never retry non-idempotent customer creation automatically. This prioritizes single-use over replaying a partially completed signup. Existing broader partial-creation recovery is not redesigned here.
- Preserve the existing public method signatures for external callers. A focused core completion path may be introduced if needed to enforce this boundary without changing general DAO semantics.

### 5. Malformed browser login

Handle invalid password encoding/decryption as an authentication failure using the existing generic error envelope, not an account-dependent uncaught exception. Do not log the input or reveal whether the account exists. Preserve existing credential throttling, password encodings and HTTP status conventions; no cryptographic algorithm changes are involved.

## Frontend design

Keep the existing visual identity, controls, spacing and auth-page structure. This is a security/integration repair, not a redesign. Follow the existing form/footer/focus conventions and provide keyboard-accessible actions.

### State and request ownership

- Scope current-user reads to an authentication/identity generation. Logout, session expiry, successful identity transitions and newer identity reads supersede earlier results. A superseded response must not update either user store, reinitialize tenant caches, or cause caller-side success navigation.
- Reuse existing auth/user/cache services. Do not introduce another global auth store. Keep secondary settings/storage failures distinct from authentication failures.
- Clear pending MFA state when authentication/challenge validity is lost. Give the sign-in component a real path back to credentials; wire its existing cancel output. Stop obsolete subscriptions on component teardown.
- Preserve credentialed requests, plugin prefixing and non-ROOT paths. The headless JWT API is unchanged.

### Login, MFA and form flow

```text
Credentials → wait for successfully loaded auth options → one login request
    ├─ ordinary account → initialize current identity → existing destination
    ├─ forced reset → existing token-bearing reset route
    └─ MFA setup/verify → one verification request
           ├─ success → initialize current identity → existing destination
           ├─ invalid code → keep input usable and show one error
           └─ expired/invalidated challenge → clear pending state → credentials
```

- Do not treat unloaded/failed auth options as an MD5 configuration. Provide a loading/retry state before credentials can be submitted with the selected encoding.
- Add local pending flags, handler guards and finalization to login, reset and MFA submissions. Disable only the relevant action while pending; no global interaction lock.
- Make MFA verification a form with Enter submission and a real cancel/back action. QR loading failure must offer retry/back guidance without silently regenerating a different accepted enrollment.
- Revalidate profile password confirmation when the new password changes, following the existing reset-page pattern and teardown conventions.

### Errors and password reset

- Give application errors and transport errors exactly one feedback owner. Keep generic invalid-credentials text, but do not suppress offline/HTTP failures without replacement feedback.
- Validate reset-settings application status before displaying the form. Invalid/expired tokens show clear request-new-link/back guidance; transport failures show retry/back instead of an empty card.
- Permit a token-bearing email reset route even when a browser session exists, subject to backend token validation. Preserve the existing in-progress forced-reset marker; do not silently discard that marker or switch to another account.
- **User-confirmed cross-account journey:** when signed in as account A and successfully resetting account B, explicitly sign out A on the backend and frontend, then show sign-in. Capture the initiating browser identity before the reset and compare it with the reset result; do not replace A with B in frontend state. Reuse the existing logout endpoint/service after successful reset rather than changing the shared reset endpoint's session contract. If logout fails, the password reset remains successful; clear frontend state, show sign-in, and accurately report that backend sign-out could not be confirmed. A failed reset must not trigger this logout.
- With no existing session, successful email reset continues to sign-in. Keep the existing same-account forced-reset/session behavior outside the cross-account change; do not redesign that separate journey.
- Reuse existing translated messages where accurate; add the minimum localized keys for genuinely new states. Avoid account-disclosing error text or secret values in notifications/logs.

## Cleanup, dependencies and guidance

Remove only verified dead code/duplication touched by these fixes. Retain public shims/methods needed by external binaries. Unused browser bcrypt dependencies or unrelated stylesheet cleanup do not justify a separate change here. Do not update a dependency merely because a newer version exists; JJWT 0.13.0 is already aligned with the checked upstream release.

Update the existing v7 backend/persistence/Angular/verification references and relevant user/operator documentation with the actual implemented retry window, restart limitation, token lifetime/legacy-link impact, conditional-write boundaries, MFA expiry recovery and error-feedback ownership. Revise existing sections rather than create competing documents or repeat guidance.

### Security review follow-up (2027-01-02)

The user requested work on all review findings, retaining wildcard CORS for existing installations and supporting Docker Compose `.env` configuration through the same Tomcat property source as `ui.allowed.address`.

- [x] Extend `ApiOriginFilter` with `cors.allowed.origins`; missing, blank or a single unresolved placeholder retains `*`. Reject unresolved entries in lists. Explicit HTTP(S) origin lists use exact matching, reject malformed configuration before the installer's success signal, and add `Vary: Origin`. Keep existing methods/headers and do not enable credentialed CORS. Handle standard public/private preflight after IP restrictions and before application authentication, with HSTS ahead of short-circuits; leave other routes under their existing policy chain.
- [x] Verify defaults, origin denial, preflight, ordinary OPTIONS, native requests without Origin, and non-ROOT routing with focused failing/passing tests. Maven package, all six Angular suites, deployment/configuration fixtures, syntax/shared-library checks and WAR inspection passed on Maven 3.10/JDK 27 (Java 25 release target). Independent review found startup-signal and HSTS ordering defects; both have failing/passing regressions. Update existing deployment/build guides, context templates and backend skill; no new dependency or Docker renderer is needed. Live Tomcat/Compose, standalone/external plugins and JDK 25 execution remain unverified; PostgreSQL fixtures were skipped without a test database.
- [ ] Resolve compatibility decisions before changing mutating GET routes, audit coverage or CSRF enforcement. Trace first-party, `main` and available binary callers, then update callers and audit metadata with the selected migration.
- [ ] Coordinate authenticated device telemetry/acknowledgements and MQTT identities with deployed launcher versions and embedded/external brokers. The current launcher signs reports, Device Log calls and confirmations. Configure direct REST URLs because the launcher stops at redirects. Reports and uploads require JSON `status=OK`. An unsigned request or shared credential with a client-selected identifier cannot establish individual device ownership. Server-only changes must not silently reject deployed agents.
- [x] The user confirmed JWT API compatibility must be preserved despite having no current integrations. Keep password-based JWT login without mandatory TOTP, its request/response fields, bearer-only access, and existing expiry, revocation, permission and tenant behavior. Extend the existing JWT tests and documentation; do not add a replacement API-key framework or claim browser MFA covers API login.
- [ ] Obtain an explicit migration decision before replacing password storage. A future storage change must keep the confirmed JWT credential format unless separately approved. The original design's deferred migrations are not implicitly approved implementations.

Unchecked items remain open findings. Deployment, external-client compatibility and unperformed runtime checks must not be reported as verified.

#### Confirmed Launcher plugin signature input

The user is updating Launcher and confirmed the proposed input for these plugin
requests: `X-Request-Signature = uppercaseHex(SHA1(UTF8(hash.secret + deviceId)))`.
Here `deviceId` is the device number string used by SyncResource and the `{number}`
path parameter, not a database integer ID. Concatenate without a separator,
trimming or case conversion; use the logical number before URL encoding, not the
request URI, domain or application context path.

- `GET /rest/plugins/devicelog/log/rules/{number}` (and `/rest/public/plugin-devicelog/rules/{number}`)
- `POST /rest/plugins/devicelog/log/list/{number}` (and `/rest/public/plugin-devicelog/list/{number}`)
- `POST /rest/plugins/devicereset/public/{number}`
- `POST /rest/plugins/devicereset/public/reboot/{number}`
- `POST /rest/plugins/devicereset/public/password/{number}`

**Implementation status (2027-01-02):**
- [x] **Staged compatibility in `DeviceLogPublicResource`:** When `secure.enrollment=1`, invalid `X-Request-Signature` headers are rejected with `PERMISSION_DENIED` before device lookup on both legacy and new Device Log `rules` and `list` routes. Missing headers remain accepted for backward compatibility with deployed unsigned launchers.
- [ ] **TODO (next version):** Reject missing `X-Request-Signature` when `secure.enrollment=1` in both `SyncResource.updateDeviceInfo` (`/rest/public/sync/info`) and `DeviceLogPublicResource` once deployed launchers are upgraded.
- [ ] **External `devicereset` plugin:** Source and binaries are unavailable here. Verify signature enforcement and the response contract against the deployed plugin. The launcher accepts JSON `status=OK` or an empty 200/204 for confirmations only. Errors and malformed bodies block reset and reboot.

Existing Sync and long-polling signature rules are unchanged.
Shared-secret checks are not independent per-device authentication or request-body
integrity protection. The retention/performance tasks below do not implement this
separate compatibility-sensitive change.

## Plugin retention and measured performance follow-up (2027-01-02)

### Status, intent and scope

The user approved the approaches below in the January 2 discussion. The written
details received an independent builder review with no important planning gaps;
the user subsequently requested implementation after consolidation into this
document. This follow-up does not mark the earlier security findings complete or
authorize live database changes, deployment, installation, commits or pushes.

The aim is to bound historical data growth and reduce unnecessary database work
without losing transactional integrity or breaking plugin loading. This is four
separable work packages, not a framework replacement. The existing compatibility,
single-instance and change-preservation constraints continue to apply.

Public upload resource protection remains higher priority than batch-write
optimization. Request-size, frequency, concurrency and record-count thresholds
need a bounded-load design before implementation; no arbitrary values are approved
here. No real SMTP send, deployment-policy change or upload of CSP reports to an
external service is included.

### Approaches

- **Selected: extend existing plugin facilities.** Add per-tenant retention to
  Push and Audit using their persistence, settings and task-module conventions.
  Keep Device Info writes synchronous and transactional. Evaluate CSP and slow
  queries before enforcing policy or changing SQL.
- **Not selected: external cleanup jobs or a new shared job platform.** These
  would split plugin ownership and require additional deployment coordination.
- **Not selected: asynchronous upload queues, bulk main-record ID redesign,
  immediate enforced CSP or speculative indexes.** These increase failure and
  compatibility surfaces without current measurements justifying them.

### 1. Push and Audit database retention

**User-visible behavior:** Each plugin has independent settings for automatic
cleanup and retention days. Automatic cleanup defaults to off, including after an
existing database upgrade. An enabled policy requires positive retention days.
Missing settings mean off, not inherited deletion. Never overload zero to mean
delete all.

Keep Push's existing confirmed manual cleanup and add equivalent confirmed manual
cleanup to Audit. New operations are mutations, not new destructive GET routes.
Retain the legacy Push route until its compatibility migration is separately
resolved. Show actual manual deletion counts; an error must not display success.

Settings remotes consume a minimal read-only identity/permission interface from
the shared UI kit, provided by core from its existing state. Do not copy a global
user store or expose credentials. Ownership checks must include the core identity
generation at transition start, not just the session symbol updated after the new
user loads. Without a core provider, destructive settings fail closed. The same
interface serves embedded and standalone WAR remotes loaded by the core shell.

**Ownership and permissions:**

- All deletion SQL explicitly scopes customer ID and cutoff. A client-supplied
  tenant ID cannot select another tenant's records.
- Push manual cleanup preserves its current device-access restrictions.
- Automatic retention is tenant-wide, not limited to the devices visible to the
  user who enabled it. Configuration requires plugin management/deletion
  authority and unrestricted device access; viewing records is insufficient.
- Builder proposal: retain `plugin_push_delete` for Push and introduce a separate
  Audit management/deletion permission, initially granted only to the standard
  administrator roles using repository role-selection conventions. Do not turn
  `plugin_audit_access` into delete authority. Existing custom roles do not gain
  destructive authority automatically.
- Tenant policies never delete Audit rows with a null customer ID. Global audit
  retention is outside this scope.

**Persistence and lifecycle:** Use additive plugin-owned Liquibase migrations for
settings and permissions; preserve released changesets and existing history.
Register Audit's settings page and permission metadata for embedded and standalone
packaging. Reuse local settings patterns, not a new cross-plugin abstraction.

Reuse `BackgroundTaskRunnerService` and plugin task initialization to run daily.
The task passes explicit tenant IDs; it does not borrow or manufacture a logged-in
user. Page enabled tenants and delete old records in finite batches with separate
short transactions. Bound the work per run, resume remaining backlog on later
runs, and prevent overlapping runs in the supported single-instance deployment.
Do not deploy the same plugin twice to obtain duplicate scheduled jobs. Recheck
policy between batches so disabling stops subsequent batches. A batch already
admitted may finish; disabling does not undo committed deletion.

A failed cleanup batch rolls back that batch. Earlier committed batches remain
deleted; report this as partial progress, not all-or-nothing cleanup. Keep failures
isolated between tenants, use the next scheduled run rather than a tight retry
loop, and obey shared executor shutdown/rejection behavior. Exact internal batch
and per-run budgets are builder choices to validate with representative data.

Delete only `plugin_push_messages` history and tenant-owned Audit history.
Do not change scheduled pushes, delivery queues, MQTT state or file-log rotation.
Record cleanup actions/settings changes with actor or system identity, tenant,
cutoff and outcome/count, without record payloads or recursive auditing.

### 2. CSP evaluation, not enforcement

Deliver a deployment-oriented evaluation/checklist in the existing installation
guide. Do not add an enforced application policy or a new report collector now.
A test deployment may use `Content-Security-Policy-Report-Only` after approval of
that deployment change. Browser diagnostics are sufficient for initial evidence.

Use the actual public console origin and explicitly trusted plugin origins.
`BASE_DOMAIN` alone does not determine these; `PUBLIC_BASE_URL`/`base.url`, proxy
paths and independent plugin origins must be considered. Never expand trust from
an arbitrary Host header, development URL or unreviewed remote registration.

Inspect Native Federation remote manifests, imported modules, import maps,
runtime styles, images/fonts and WebSocket connections in the built application.
Determine whether nonces, hashes or narrowly scoped additional source types are
needed from that evidence; do not preemptively allow wildcard scripts or unsafe
execution. Test embedded and standalone plugins at ROOT and non-ROOT paths.

Report-only does not block attacks and is not a completed CSP security control.
Do not change existing CORS or claim CSP establishes plugin sandboxing. Return
with the observed violations and a proposed enforceable policy before activation.

### 3. Device Info batch writes without partial persistence

Keep `DeviceInfoDAO.saveDeviceDynamicData` synchronous under its existing
request-wide transaction. Preserve the main-record insert and generated-key
assignment. Collect child rows by group and insert them with bounded multi-row
statements, keeping bind counts below PostgreSQL limits. An empty group produces
no statement. Do not introduce a second session or commit between chunks.

Any main or child insert failure must propagate through the transactional
boundary and roll back every write from that upload. Preserve device/customer
ownership validation and record association. Database commit precedes successful
completion; do not move location events before the DAO transaction returns.

Do not add automatic server retries, an in-memory upload queue, request IDs or
deduplication in this optimization. A lost response after commit can still cause
duplicate client retries. A post-commit event failure must not be described as a
database rollback. Existing HTTP/application error semantics remain unchanged
unless separately approved after client review. Pro upload/retry behavior is
unavailable, so no end-to-end no-loss or exactly-once guarantee is possible.

Measure SQL executions, elapsed time and transaction/connection occupancy with
the same bounded representative requests before and after. Mapper invocation
counts alone do not establish network round trips or throughput gains.

### 4. Slow-query baseline

Start with Audit page and count queries using the same representative data,
filters, sort and page depths. Provide an opt-in reproducible fixture/script for
a disposable test database. Use synthetic data; require an explicit test target
and do not read production credentials or operate on a live database by default.

Record PostgreSQL version, data distribution, existing indexes, execution plans,
elapsed time and buffer activity. Preserve API pagination, exact totals, stable
ordering and tenant/permission predicates. Keep page/count predicates shared.

This phase changes no product query, index, API, pool size or database-global
configuration. A measured bottleneck produces a separate targeted proposal with
before/after evidence, not an automatic optimization commitment.

### Follow-up verification and planning checklist

- [ ] Retention: off/missing defaults; invalid days; role and device restrictions;
  cross-tenant denial; exact cutoff; null-tenant audit preservation; deletion
  counts; finite batches/backlog; failure isolation; disable during a run; no
  overlap; rejection/shutdown; unchanged queues and scheduled pushes.
- [ ] Upgrade: existing data and policies preserved; plugin migration reruns;
  permission grants and custom-role behavior; embedded/standalone metadata and
  self-contained migrations. Rollback never restores already deleted history.
- [ ] Upload: real PostgreSQL tests through the Guice/MyBatis transaction path,
  forcing a later chunk to fail after earlier writes; assert full rollback and
  correct child IDs, optional groups, empty input and ownership behavior.
- [ ] Performance: comparable request/query fixtures, documented environment and
  SQL/latency/connection results; no unmeasured speedup claims.
- [ ] CSP: inspect built resources and real browser loading for each available
  packaging/path combination; list unavailable commercial plugins and runtime
  checks rather than treating source inspection as browser verification.
- [ ] Implementation: follow the repository's
  [verification guide](../.agents/skills/hmdm-v7/references/verification.md),
  including focused fail/pass regressions, full affected suites and generated
  WAR/shared-library/context checks. Report skipped PostgreSQL/runtime checks.

Internal class/column names, SQL chunk sizes, bounded run budgets, fixture sizes
and focused test placement are implementation choices, not additional product
options. Explain material behavior changes rather than silently expanding scope.

## Plugin retention and performance implementation plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use `subagent-driven-development`
> or `executing-plans` to implement this plan task-by-task. Track progress with the
> checkboxes below, in this existing document; do not create another plan file.

**Goal:** Deliver opt-in tenant history retention, transactional Device Info child
inserts, a reproducible Audit query baseline and plugin-aware CSP evaluation.

**Architecture:** Keep ownership in each plugin and reuse existing resource,
MyBatis and background-task conventions. Preserve old methods and add narrow
operations where response counts or transaction boundaries require them. Ship
retention off; do not enforce CSP or optimize unmeasured queries.

**Tech Stack:** Java 25, Tomcat 11, Guice, MyBatis, PostgreSQL, Liquibase, Angular
22, JUnit/Mockito and existing Angular tests; no new runtime dependencies.

**Spec:** The preceding “Plugin retention and measured performance follow-up”
section of this document. Earlier authentication work remains a separate scope.

### Global constraints

- Preserve all existing staged/unstaged work. No commits, pushes, installations,
  external uploads, live database changes or deployment changes.
- Support embedded plugins and standalone WARs, ROOT and non-ROOT core paths.
- Keep Java 25, Tomcat 11, Angular 22 and existing libraries. No Redis or new job
  platform. Run one Maven build per checkout; preserve external public methods.
- Read the affected v7 guides and trace current/main/available binary callers
  before changing behavior. Report absent Pro/commercial binaries.
- Use a disposable, explicitly configured `HMDM_TEST_PG_URL` for real database
  verification. If unavailable, report the integration checks skipped, not passed.
- These are independently testable packages: Push retention, Audit retention,
  Device Info writes, then measurement/documentation. Resource-protection threshold
  design is not silently replaced by batching and remains higher priority work.

### Review focus

1. Missing/disabled settings after upgrade must never initiate deletion (Tasks 1–2).
2. A restricted user or forged tenant ID must never widen cleanup scope (Tasks 1–2).
3. A later child batch failure must roll back earlier successful inserts (Task 3).
4. Restart, tenant switching and late UI responses must not apply another policy
   or start duplicate/overlapping jobs (Tasks 1–2).
5. Missing Pro/plugin runtime evidence and unavailable PostgreSQL must remain
   visible verification gaps, not inferred compatibility or performance (Tasks 3–5).

### Task 1: Push retention, end to end

**Files:** Under `plugins/push/src/main/java/com/hmdm/plugins/push/`, modify
`persistence/PushDAO.java`, `persistence/mapper/PushMessageMapper.java`,
`persistence/mapper/PushMessageMapper.xml`, `rest/PushResource.java` and
`guice/module/PushTaskModule.java`; create
`persistence/domain/PushRetentionSettings.java` and
`service/PushRetentionService.java`. Modify
`plugins/push/src/main/resources/liquibase/push.changelog.xml`,
`hmdm_install.sh` and `tests/deployment.sh`. In
`plugins/push/src/main/web/projects/push/`, extend
`src/app/services/settings.service.ts`, `settings-facade.service.ts`,
`src/app/pages/settings/settings.{ts,html,scss}` and every existing
`public/i18n/*.json`; create `src/app/pages/settings/settings.spec.ts`.
Extend `plugins/push/src/test/java/com/hmdm/plugins/push/rest/PushResourceTest.java`;
create `persistence/PushRetentionTest.java` and
`service/PushRetentionServiceTest.java` under that test package root.
Add the minimal read-only session injection interface/export in
`server/src/main/web/projects/hmdm-ui-kit/src/`, its provider in core's
`src/app/app.config.ts`, and a read-only generation-ownership view in
`src/app/shared/services/auth.service.ts`. Verify transition invalidation in
`src/app/shared/plugin-identity.spec.ts`. When identity is unavailable, explicit
Retry reloads the host before any new plugin request.

**Interfaces:** `PushRetentionSettings` exposes `boolean autoCleanup` and nullable
`Integer retentionDays`, implements `CustomerData`, and ignores client customer
identity in JSON. Reject fractional JSON days before conversion. `PushDAO.getRetentionSettings()` and
`saveRetentionSettings(PushRetentionSettings)` derive the tenant from the current
user; writes require `plugin_push_delete` and unrestricted device access.
`deleteHistoryBatch(int customerId, long cutoff, int limit)` is an internal,
transactional, customer-scoped operation returning deleted count. The existing
`purgeOldMessages(int)` signature and behavior remain available. The new
`purgeHistory(int days)` derives current user/tenant and returns a map containing
`deletedCount` and `limitReached`; preserve restricted-device predicates.

- [ ] Add failing cases: missing settings return off/null without writing history;
  enabling with null/zero/negative days fails; a foreign customer field cannot
  alter another tenant; view/send-only and restricted users cannot save policy;
  a 500-row batch preserves a row exactly at cutoff, another tenant, queues and
  scheduled tasks. New operations delete only timestamps strictly before cutoff.
- [ ] Run `mvn -pl plugins/push -am test
  -Dtest=PushResourceTest,PushRetentionTest,PushRetentionServiceTest
  -Dsurefire.failIfNoSpecifiedTests=false -Dsurefire.timeout=120`; observe the new
  assertions fail before implementation, not merely unrelated setup failures.
- [ ] Add `plugin_push_settings` with a unique customer FK, off/null defaults and
  an enabled-implies-positive-days constraint. Upsert settings by authenticated
  customer; do not copy another customer's settings or eagerly enable defaults.
  Add it to the installer's explicit erase list and its deployment fixture.
- [ ] Add `GET`/`PUT /private/plugin-push/settings` and
  `POST /private/plugin-push/purge/{days}`. The POST uses the count-returning
  operation; keep legacy GET and constructors/public methods compatible. New
  manual requests require positive days; never introduce “delete all”. Use the
  existing response envelope and map security failures to permission denied.
- [ ] Implement per-plugin `PushRetentionService.runCleanup()`: 500 rows/delete,
  at most 100 delete batches and 1,000 examined enabled tenants per run, pages of
  100 tenants, with an in-memory last-tenant cursor for fair continuation. Advance
  the cursor after an attempted tenant even on failure; wrap when the end is
  reached. Recheck saved policy before each batch, stop on interruption and admit
  at most one run. Keep orchestration outside DAO batch transactions. Register
  once with `submitFixedDelayTask(..., 1, 24, TimeUnit.HOURS)` in PushTaskModule.
- [ ] Bound each new manual request to 100 batches too; report actual count and
  `limitReached=true` when its batch budget is exhausted, so the UI can offer
  another confirmed cleanup rather than claiming no backlog. Keep the legacy
  behavior unchanged. Log metadata/counts only and no automatic tight retry.
- [ ] Test disable between batches, saved-policy failure, cross-tenant failure
  isolation, no authenticated worker, overlap, run budgets/cursor continuation,
  scheduler registration once, interruption during policy reads and scheduler shutdown.
- [ ] Extend the existing settings page with off/retention controls and a bottom
  Save action. Preserve manual confirmation, use POST for the updated console,
  show count and budget warning together, retain edits on failure, and block saving
  while settings failed to load. Scope reads/saves to the current user/tenant
  generation; read-only/restricted users cannot configure tenant-wide retention.
- [ ] Run focused Maven tests again, then
  `(cd plugins/push/src/main/web && ./node_modules/.bin/ng test push
  --watch=false --browsers=ChromeHeadless)` and `bash tests/deployment.sh`.
  With the explicit test DB, exercise actual mapper deletes/commits, migration
  defaults/rerun, cutoff and unchanged queues. Do not substitute mock assertions
  for database behavior. Leave changes uncommitted for final review.

### Task 2: Audit retention with independent destructive permission

**Files:** Under `plugins/audit/src/main/java/com/hmdm/plugins/audit/`, modify
`persistence/AuditDAO.java`, `persistence/mapper/AuditMapper.{java,xml}`,
`rest/AuditResource.java` and `guice/module/AuditTaskModule.java`; create
`persistence/domain/AuditRetentionSettings.java` and
`service/AuditRetentionService.java`. Modify
`plugins/audit/src/main/resources/liquibase/audit.changelog.xml`,
`hmdm_install.sh` and `tests/deployment.sh`. In
`plugins/audit/src/main/web/projects/audit/`, modify `src/app/app.{ts,html,scss}`,
`src/app/app.routes.ts`, and every existing `public/i18n/*.json`; create
`src/app/audit/pages/settings/settings.{ts,html,scss,spec.ts}` and
`src/app/audit/services/settings.service.ts`. Create
`plugins/audit/src/test/java/com/hmdm/plugins/audit/rest/AuditRetentionResourceTest.java`,
`persistence/AuditRetentionTest.java` and `service/AuditRetentionServiceTest.java`.

**Interfaces:** Same local model fields, DAO method signatures, bounded result
map and service `runCleanup()` contract as Task 1, with Audit types/tables and
`plugin_audit_delete` instead of Push permission. No common retention framework.
Audit manual/configuration operations require that destructive permission and
unrestricted device access. Existing search/license interfaces are unchanged.

- [ ] Add failing resource/DAO/job tests corresponding to Task 1 and additionally:
  `plugin_audit_access` alone cannot delete/configure; null-customer records,
  another tenant and exact-cutoff records survive; a later failed cleanup batch
  leaves earlier committed counts accurately reported, never success for a failed
  request. Test custom-role permissions remain unchanged after migration.
- [ ] Run `mvn -pl plugins/audit -am test
  -Dtest=AuditRetentionResourceTest,AuditRetentionTest,AuditRetentionServiceTest
  -Dsurefire.failIfNoSpecifiedTests=false -Dsurefire.timeout=120` and confirm the
  intended failures before implementing.
- [ ] Add `plugin_audit_settings`, matching Task 1's defaults/constraints and
  installer fixture coverage. Add `plugin_audit_delete`, grant only standard
  administrator roles using `INSERT ... SELECT`, and update Audit settings-page
  metadata without changing its view permission. Never edit released changesets.
- [ ] Add `GET`/`PUT /private/plugin-audit/settings` and
  `POST /private/plugin-audit/purge/{days}`, with current-tenant DAO enforcement,
  positive manual days, count/budget results and Task 1's finite cleanup budgets.
  Add AuditRetentionService using the same lifecycle rules and explicit tenant
  identity. Record cleanup/settings metadata once; check standalone behavior
  explicitly because Audit's existing capture filter does not cover other WARs.
- [ ] Preserve the current Audit main page at its existing route; add a guarded
  settings child route and settings navigation using local/core UI conventions.
  Cover permission gating, confirmation cancel, positive days, load/save errors,
  budget messages and late responses across same-user customer switches. Do not
  grant deletion via view permission or make viewing require delete permission.
- [ ] Run focused Maven tests, Audit Angular tests with the Task 1 command
  adapted to `audit`, and `bash tests/deployment.sh`. With PostgreSQL, verify
  real tenant/null-row preservation, additive migration/rerun and grants. Inspect
  packaged plugin metadata and migration resources. Leave changes uncommitted.

### Task 3: Device Info child batches in one upload transaction

**Files:** Modify
`plugins/deviceinfo/src/main/java/com/hmdm/plugins/deviceinfo/persistence/DeviceInfoDAO.java`,
`persistence/mapper/DeviceInfoMapper.java` in that package root and its existing
`DeviceInfoMapper.xml`; create
`plugins/deviceinfo/src/test/java/com/hmdm/plugins/deviceinfo/persistence/DeviceInfoBatchWriteTest.java`.

**Interfaces:** Keep `saveDeviceDynamicData(List<DeviceDynamicInfo>)` and all
existing mapper methods. Add five mapper methods returning `int`:
`insertDeviceGroupBatch(List<DeviceDynamicInfo>)`, `insertWifiGroupBatch(...)`,
`insertGpsGroupBatch(...)`, `insertMobileGroupBatch(...)` and
`insertMobile2GroupBatch(...)`. Lists contain only records with the named group
and a successfully generated main ID; bind the full record rather than inventing
a single-use row wrapper. Chunk at 500 records, never commit between chunks.

- [ ] Add a failing DAO test with 501 complete records: 501 main inserts, two
  child calls per each of five groups, no legacy per-child calls, and exact
  generated-ID association. Cover empty lists, mixed optional groups and a later
  child-insert failure propagating out of the transactional boundary.
- [ ] Add an opt-in real PostgreSQL fixture through a Guice/MyBatis transactional
  injector and test-only schema. Force the second child chunk to violate a real
  constraint after earlier writes; a fresh verification connection must see zero
  committed upload rows. Also prove a successful request commits all groups and
  valid device/customer identity is preserved. No new server or DB installation.
- [ ] Run `mvn -pl plugins/deviceinfo -am test -Dtest=DeviceInfoBatchWriteTest
  -Dsurefire.failIfNoSpecifiedTests=false -Dsurefire.timeout=120`, record the
  intended failure, then implement bounded child inserts and rerun to green.
  Keep one request transaction, the same main-key generation and post-DAO event
  ordering; preserve existing HTTP/application error semantics.
- [ ] Compare pre/post SQL execution counts and elapsed/connection-held time in
  the same PostgreSQL fixture; distinguish measured values from estimates. Do
  not claim Pro retries or lost-response deduplication have been validated.

### Task 4: Reproducible Audit query baseline without product SQL changes

**Files:** Create
`plugins/audit/src/test/java/com/hmdm/plugins/audit/persistence/AuditQueryBaselineTest.java`;
update `BUILD.md` with an opt-in command and dataset/environment description.

**Interfaces:** JUnit requires both `HMDM_TEST_PG_URL` and
`HMDM_TEST_QUERY_BASELINE=true`; otherwise it skips. Use one disposable session
with temporary tables, synthetic data and production MyBatis Audit statements,
not production credentials or database-global settings.

- [ ] Write the fixture and tests for the actual page/count pair: two tenants,
  deterministic timestamp ties, no filter/date filter/text filter, first/deep
  pages, and exact totals. Seed 100,000 synthetic rows with a fixed distribution;
  use existing Audit indexes and `ANALYZE` only on temporary tables.
- [ ] Assert no persistent schema/data mutation, current tenant isolation and
  shared page/count predicates. Print only PostgreSQL version, dataset/parameter
  metadata, `EXPLAIN (ANALYZE, BUFFERS)` results and timings, not sensitive rows.
- [ ] Run `HMDM_TEST_QUERY_BASELINE=true mvn -pl plugins/audit -am test
  -Dtest=AuditQueryBaselineTest -Dsurefire.failIfNoSpecifiedTests=false
  -Dsurefire.timeout=120` only with the explicit test URL. Without it, verify
  skip behavior and document the missing performance evidence. No index/query,
  pagination, pool, cache or server configuration changes in this task.

### Task 5: CSP evaluation guidance and complete verification

**Files:** Extend `install/README.md` in its existing network/proxy guidance,
`BUILD.md` test commands and affected `.agents/skills/hmdm-v7/references/`
`persistence.md`, `angular.md`, `operations.md` and `verification.md` sections;
update this plan's checkboxes with actual results rather than adding reports.

**Interfaces:** No application response-header policy or collector. The operator
checklist identifies console/public/plugin/WebSocket origins and built resources,
and requests approval before activating report-only headers on a deployment.

- [ ] Document retention defaults, per-plugin permissions, permanent deletions,
  finite cleanup budgets, backlog/partial progress and independent file rotation.
  Document CSP inspection for embedded/standalone, ROOT/non-ROOT, Native Federation,
  import maps, dynamic styles and trusted production origins. Explain that CORS
  and `BASE_DOMAIN` do not define the entire CSP and report-only blocks nothing.
- [ ] Inspect built shell/plugin resources to record actual source requirements.
  Use an available approved browser/test deployment for runtime evidence; do not
  invent a passing policy or deploy one without approval. List unavailable Pro,
  external-plugin, SMTP and standalone runtime checks explicitly.
- [ ] Run `mvn -version`, `mvn package -Dsurefire.timeout=120`, all core/five-plugin
  Angular suites, and the full repository verification-guide commands. Rebuild
  affected frontends using `mvn package -Pfrontend -Dsurefire.timeout=120` before
  treating archived frontend assets as current. Do not run concurrent Maven jobs.
- [ ] Inspect generated WARs, standalone `web.xml`, plugin-owned migrations,
  `target/shared-libs/` and `server/target/context.xml`. Verify fresh/upgrade
  defaults with PostgreSQL when available and retain Java 25 class target. Record
  unperformed JDK 25, live Tomcat/Compose and browser/plugin checks accurately.
- [ ] Perform final independent code review against the complete diff, separating
  pre-existing changes from these tasks. Fix confirmed regressions with failing/
  passing tests, run `git diff --check`, and report delivered scope plus gaps.
  Do not commit, push, deploy or enable cleanup for the user.

## Verification before completion

- Extend existing focused tests where practical. For each behavioral fix, observe the regression fail before the implementation and pass afterward. Avoid one new test per trivial helper or tests that merely inspect source text.
- Exercise concurrent/superseded transitions deterministically: MFA threshold across sessions and simultaneous attempts; concurrent QR initialization/acceptance versus administrative changes; profile update versus role/access changes; missing-token initialization versus password reset; reset-token double consumption/replacement; signup token double consumption and whitespace email.
- Verify actual SQL predicates/row counts and use a disposable PostgreSQL test database for database concurrency when available and authorized. Substituted persistence probes alone cannot establish transactional behavior. Do not touch production databases or imply skipped integration checks passed.
- Frontend coverage includes delayed identity responses after logout/impersonation, pending MFA expiry, auth-options failure/delay, password-confirmation changes, invalid reset settings, transport failures, and overlapping submissions. Test both application errors and HTTP errors. For cross-account reset, verify that success ends A's backend session without authenticating as B, failure leaves A signed in, and logout failure reports reset success separately from unconfirmed sign-out. Preserve same-account forced-reset coverage.
- Run the repository's required Maven, Angular, shell/deployment/config/shared-library and diff checks after implementation. Use Maven 3.10/JDK 27 locally; JDK 25 compatibility remains unverified unless that JDK becomes available without an unapproved installation. Confirm generated Java target 25.
- Inspect generated WAR/shared libraries/context and release packaging only when affected; preserve secret-free artifacts. Do not declare a release archive refreshed unless rebuilt and checked against final sources.
- Perform a final independent review of the complete fix diff against this design. Report verification results and remaining gaps, especially Tomcat/browser ROOT/non-ROOT flows, actual SMTP, external twofactor/LDAP plugins, and runtime database concurrency.

## Approval boundary

Approval covers this targeted fix scope and its explicit behavior changes: five-failure window enforcement across sessions on one process, one-minute recovery resend admission, timestamp-based legacy reset-link expiry, single-use signup token claiming with fresh-link retry after failure, and reset-link handling with existing browser sessions, including the user-confirmed explicit sign-out of account A after resetting account B. It does not authorize deployment, a live database change, software installation, commits, dependency uploads, password-format migration, or a distributed authentication redesign.
