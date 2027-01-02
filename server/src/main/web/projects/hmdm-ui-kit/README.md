# Headwind UI kit

Shared Angular controls, services and plugin interfaces used by the shell and
Native Federation remotes. Export supported APIs through `src/public-api.ts`.

Follow the shared [frontend workflow](../../../../../../BUILD.md#frontend-development)
to build/watch the kit before its linked consumers. Maven's `ui-library` module
owns this ordering in reactor builds; plugins consume the shell's `dist/hmdm-ui-kit`.

See [regression checks](../../../../../../BUILD.md#regression-checks) for consumer
suites, including real-control coverage in core and Push. The kit currently has
no dedicated specs or configured E2E target. This repository uses a local package
link; publishing to npm is not part of its build or deployment workflow.
