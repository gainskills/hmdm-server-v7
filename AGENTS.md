# Headwind MDM Server v7

This repository contains the Java 21 backend, Tomcat 10.1+ / Tomcat 11 WARs (preferring current production releases) and Angular 22 web console for Headwind MDM. Use Maven 3.10 with JDK 21 or JDK 27 when checking build-tool compatibility. Keep Java 21 as the release target and configure annotation processors explicitly for JDK 23+. PostgreSQL stores the data and Liquibase manages migrations.

## Work within the request

- Treat questions, reviews and requests for suggestions as read-only unless the user also asks for changes. Suggest unrelated improvements separately. Push only on explicit request.
- Inspect the current diff before editing. Preserve the user's staged and unstaged work. Find a comparable implementation and follow its conventions.
- State assumptions that affect the outcome. If plausible interpretations would change behavior or scope, explain the tradeoff and clarify before acting. For multi-step work, give a brief plan with a check for each goal.
- Make the smallest change that solves the problem. Avoid over-implementation, over-checking, speculative options, redundant validation across layers once an authoritative boundary enforces it, one-off abstractions, unrelated formatting and opportunistic refactors. Remove only dead code your own changes create.

## Apply the v7 contracts

For implementation and review, use the repository skill [hmdm-v7](.agents/skills/hmdm-v7/SKILL.md). If skill discovery is unavailable, open that file directly. Read only the linked guides for the affected areas. Their constraints apply across module boundaries.

- Preserve customer isolation, permission checks, secret handling and cross-cutting consistency. Validate ownership of client-supplied foreign IDs at the DAO layer, resolve optional Tomcat context parameters consistently, use native PEM TLS across Tomcat 10.1+/11 and MQTT, and keep sensitive data out of logs, audit trails and process arguments.
- Protect deployed Android clients and both embedded and standalone plugins (including standalone `web.xml`, `Initializer`, non-ROOT context paths and shared-library contracts). Before narrowing public behavior, check callers in this checkout, on `main` and in available external binaries. Confirm user-visible or external contract changes with the user first. Report unavailable binaries.
- Edit source files. Inspect generated WARs, JARs, `server/target/context.xml` and `target/shared-libs/` when verifying packaging.
- For performance work, check query counts, batch and queue bounds, overload behavior and shutdown. Distinguish measured results from estimates. Profile representative workloads before adding parallelism or hardware-specific acceleration.

## Verify the outcome

See [BUILD.md](BUILD.md#frontend-development) for frontend commands and [install/README.md](install/README.md) for the Ubuntu and Docker release layout.

Reproduce bugs with a failing test where practical. Exercise invalid inputs for validation changes. For refactors, compare behavior before and after.

Run the [verification checks](.agents/skills/hmdm-v7/references/verification.md) before declaring implementation changes complete. For documentation-only edits, check links, examples, skill metadata and the diff. Report results and any gaps accurately.
