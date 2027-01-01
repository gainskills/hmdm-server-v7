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

Update the existing v7 backend/persistence/Angular/verification references and relevant user/operator documentation with the actual implemented retry window, restart limitation, token lifetime/legacy-link impact, conditional-write boundaries, MFA expiry recovery and error-feedback ownership. Do not create competing sources of reusable guidance.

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
