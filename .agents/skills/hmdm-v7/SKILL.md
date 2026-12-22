---
name: hmdm-v7
description: Implement, review and verify Headwind MDM v7 changes against this repository’s compatibility, tenant isolation and deployment requirements.
---

# Headwind MDM v7

Read only the references that apply to the requested work. For changes spanning modules, trace both sides of each affected contract before editing.

| Task | Required reference |
|---|---|
| Module layout, Maven, plugin binaries, standalone WARs, shared libraries | [Architecture](references/architecture.md) |
| Java REST, auth, sessions, files, Android protocols, lifecycle | [Backend](references/backend.md) |
| DAOs, tenant permissions, MyBatis, PostgreSQL, Liquibase | [Persistence](references/persistence.md) |
| MQTT, device commands, long polling | [Notifications](references/notifications.md) |
| Angular, route guards, plugin state, password forms | [Angular](references/angular.md) |
| Installation, upgrades, Tomcat, certificate renewal, shell scripts, logging | [Operations](references/operations.md) |
| Build, test and release checks | [Verification](references/verification.md) |

Use the actual diff and callers to decide which checks apply. For reviews, report findings with file and line, impact and supporting evidence. Distinguish reproduced failures from unverified risks.
