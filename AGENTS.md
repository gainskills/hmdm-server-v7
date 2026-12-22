# Headwind MDM Server v7

This repository contains the Java 21 backend, Tomcat 10.1 WARs and Angular 20 web console for Headwind MDM. Maven builds the server and plugins. PostgreSQL stores the data and Liquibase manages migrations.

## Work within the request

- Treat questions, reviews and requests for suggestions as read-only unless the user also asks for changes. Suggest unrelated improvements separately. Push only on explicit request.
- Inspect the current diff before editing. Preserve the user's staged and unstaged work. Find a comparable implementation and follow its conventions.
- State assumptions that affect the outcome. If plausible interpretations would change behavior or scope, explain the tradeoff and clarify before acting. For multi-step work, give a brief plan with a check for each goal.
- Make the smallest change that solves the problem. Avoid speculative options, one-off abstractions, unrelated formatting and opportunistic refactors. Remove only dead code your own changes create.

## Apply the v7 contracts

For implementation and review, use the repository skill [hmdm-v7](.agents/skills/hmdm-v7/SKILL.md). If skill discovery is unavailable, open that file directly. Read only the linked guides for the affected areas. Their constraints apply across module boundaries.

- Preserve customer isolation, permission checks and secret handling. Validate ownership of client-supplied IDs and keep sensitive data out of logs and process arguments.
- Protect deployed Android clients and both embedded and standalone plugins. Before narrowing public behavior, check callers in this checkout, on `main` and in available external binaries. Confirm user-visible or external contract changes with the user first. Report unavailable binaries.
- Edit source files. Inspect generated WARs, JARs and `target/` output when verifying packaging.

## Verify the outcome

Reproduce bugs with a failing test where practical. Exercise invalid inputs for validation changes. For refactors, compare behavior before and after.

Run the [verification checks](.agents/skills/hmdm-v7/references/verification.md) before declaring implementation changes complete. For documentation-only edits, check links, examples, skill metadata and the diff. Report results and any gaps accurately.
