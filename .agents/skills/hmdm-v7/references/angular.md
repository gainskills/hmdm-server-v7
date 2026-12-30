# Angular console

## Password encoding contract (`AuthService`)

- `preparePassword()` (RSA-encrypts when `transmit.password=true`, MD5 otherwise) is **only** for `POST /rest/public/auth/login`.
- `hashPasswordMd5()` (uppercase MD5) is for all non-login password mutations (`PasswordResetResource`, `UserResource`, `SignupResource`).
- Never log password form values to `console.log`.

### HTTP/2 & empty-body safety (`responseAlertInterceptor`)

Check numeric status codes (`event instanceof HttpResponse && (event.status < 200 || event.status >= 300 || event.body?.status === 'ERROR')`) with optional chaining `event.body?.message` — never check `event.statusText !== 'OK'` (empty on HTTP/2).

## Auth boot, tenant caches & route guards

- `App.ngOnInit()` must emit `isAuthenticated.next(false)` if initial authentication fails (preventing deadlocked guards), while catching errors from secondary calls (`fetchSettings`, `fetchStorageLimit`) individually so an authenticated user is not logged out on transient errors. Avoid duplicate boot `GET users/current` calls (e.g., in `UserStateService` constructor).
- Clear cached user/tenant state in **every** root singleton (`AuthService`, `UserStateService`, `PluginsStateService`, `LicenseService`, `UsersFacadeService`, `ConfigurationsOptionsService`, `GroupsOptionsService`) on logout, 403 session expiry, and user/customer impersonation — and never permanently cache transient HTTP/403 errors via `shareReplay(1)`. Distinguish permission-denied 403s on export endpoints from session expiry in `responseInterceptor`.
- Guards must never hang on `filter(Boolean)` when `isAuthenticated` is `false`; always `take(1)` (including `isAnonymousGuard`) and return a `UrlTree` redirect (preserving `returnUrl` or pending password-reset `?token=`).
- Keep `hasPermissionGuard` on core routes in `app.routes.ts` aligned with `SIDE_MENU_TREE` and backend REST permissions (including `/home/alerts` -> `alerts`, and gating `menu.settings` children individually rather than hiding `settings/plugins` behind `settings`).
- `HasPermissionDirective` must check `viewContainer.length === 0` before `createEmbeddedView` so `currentUser` updates never duplicate DOM nodes.

## WebSockets, URLs, zone performance & hygiene

- Resolve WebSocket URLs against `document.baseURI` (never relative `'ws/alerts'`), guard alert WS connections with `hasPermission('alerts')`, handle errors, and reconnect on impersonation.
- Support standalone plugin WARs and non-ROOT context paths: route plugin URLs (including 2FA QR) through `baseUrlInterceptor` / `__DYNPLUGINS__`, and wrap dynamic URL path/query segments in `encodeURIComponent` / `HttpParams`. Guard `JSON.parse` on raw XHR uploaders (or use `HttpClient`).
- Run global DOM listeners and timers (`IdleService`, `VersionCheckerService`) inside `NgZone.runOutsideAngular()`, use passive scroll/touch listeners and remaining-time `setTimeout` instead of fixed polling intervals, unsubscribe prior listeners before re-initializing, and tear down on logout/destroy.
- Keep `federation.config.mjs`, `tsconfig.federation.json`, and Angular/Native Federation versions aligned across `core`, `hmdm-ui-kit`, all 6 plugins, and `plugin-dev/templates/simple`. Memoize `hmdm-table` cell-renderer inputs and prefer `OnPush` + signals for new components.
- Avoid duplicating shared services/types between `projects/core` and `projects/hmdm-ui-kit`, and keep production code free of debug `console.log` statements.

## Plugins & intentionally omitted v7 pages

- `PluginsStateService` owns per-customer active/available plugin state (with request coalescing, generation counter, and automatic reset on logout / 403 / save).
- Keep `ActionsCell` plugin filtering aligned with `isPluginValidGuard`.
- `settings/plugins` and `updates/` are supported; legacy `settings/design` is intentionally omitted in v7.
- Plugin settings forms (e.g., `devicelog` log retention days) must validate positive inputs (`Validators.min(1)`), check `res?.status === 'OK'`, and emit user feedback via `SnackBarService` from `hmdm-ui-kit`.

## UI layout & data-display contracts

- Always import `SnackBarService`, `THttpResponse`, `THttpPageableRequest`, `THttpSortableRequest`, and `TToFormGroup` from `hmdm-ui-kit` (never duplicate them in `core`).
- Maintain the full-height flex chain (`display: flex; flex-direction: column; flex: 1; min-height: 0; height: 100%`) across `core-index-main`, `core-wrapper`, `mat-tab-group` wrappers, and every plugin root `app.scss` + table page `:host` so data tables scroll inside `hmdm-table > .table-container` rather than clipping or collapsing viewport height.
- In `hmdm-table`, use nullish coalescing (`?? ''`) rather than `|| ''` so `0` and `false` values never render blank; guard `SizeCell` against `null`/`undefined`.
- Preserve backend-supplied configuration/device metadata before UI normalization (e.g., keep `requiredLauncherVersion` alongside installed `launcherVersion`, map `passwordMode: null <-> 'any'`, and preserve `newDeviceConfigurationId` / `newDeviceGroupId` when saving General Settings).
- Guard assignment/edit dialogs against saving before initial data finishes loading or after a load error, and verify `response.status === 'OK'` in service mutations so HTTP 200 `{ status: 'ERROR' }` payloads never close dialogs as successful saves.
- Keep installation status filter values uppercase (`SUCCESS`, `VERSION_MISMATCH`, `FAILURE`) to match `DeviceApplicationsStatus`, and align client-side version/split-APK checks (`isVersionUpToDate`, `url || urlArm64 || urlArmeabi`) with `DeviceStatusService`.
- Keep navigation context in `core-header` breadcrumbs (including dynamic entity names such as `Configurations / Details / <name>` and `Devices / Detailed Information / <deviceName>`) instead of duplicating in-page heading bars.
- Set `optimization.fonts: false` in production `esbuild` configs across `core` and all 6 plugins so offline production builds succeed without fetching Google Fonts.

## Frontend build dependencies

After coordinated upgrades, test the shell and generated remotes at ROOT and non-ROOT paths. Check for a single Angular runtime and UI kit. Share runtime entry points only; CDK schematics require Node APIs. Review scoped Rollup and ws overrides when updating lockfiles and remove them when patched versions resolve without them.

Check pnpm overrides and frozen lockfiles across the shell, six remotes and generator. The plugin parent owns the shared Maven build checks. Verify that UI kit changes invalidate consumers and that server cleanup preserves the kit. Profile rendering with representative table sizes before changing existing change detection.
