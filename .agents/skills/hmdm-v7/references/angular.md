# Angular console

## Password encoding contract (`AuthService`)

- `preparePassword()` (RSA-encrypts when `transmit.password=true`, MD5 otherwise) is **only** for `POST /rest/public/auth/login`.
- `hashPasswordMd5()` (uppercase MD5) is for all non-login password mutations (`PasswordResetResource`, `UserResource`, `SignupResource`).
- Never log password form values to `console.log`.
- Null/unavailable auth options are not a key-less MD5 configuration. Wait for a
  successful options load before login; show a local retry on failure.

### HTTP/2 & empty-body safety (`responseAlertInterceptor`)

Check numeric status codes (`event instanceof HttpResponse && (event.status < 200 || event.status >= 300 || event.body?.status === 'ERROR')`) with optional chaining `event.body?.message` — never check `event.statusText !== 'OK'` (empty on HTTP/2).

## Auth boot, tenant caches & route guards

- Scope identity reads on subscription to the current auth generation. Logout
  starts, false-auth events, identity transitions and newer reads invalidate old
  results before either user store, tenant caches or subscriber navigation runs.
  Invalidate before both impersonation requests; initialize only after the new
  current-user read. The transition's ownership predicate must also guard the
  impersonation response before it can start that read. Also suppress late
  login/MFA-license/init results.
- Clear pending MFA ID/state on false auth and return the sign-in UI to working
  credentials. Keep pending state alive through successful identity initialization
  so parent effects do not destroy/cancel the verifying component prematurely.
  Treat the post-identity options refresh as secondary: keep the loaded config,
  report its failure and finish the challenge; keep the generation guard after
  error fallback so session expiry/logout still suppresses success.
  Use local submission guards/finalize and teardown, Enter-enabled forms, real
  cancel/logout actions, and QR failure retry/back guidance.
- Preserve SKIP_ALERT as full suppression. Auth login/recovery/reset use the
  narrow AUTH_HANDLES_APPLICATION_ERROR context only when they own application
  feedback; the interceptor still owns transport errors. Reset-settings
  `ERROR/error.user.not.found` is an InvalidPasswordResetTokenError, not successful
  undefined settings; internal/malformed responses are loading failures. Render
  invalid-token and failed-load states distinctly; never expose a usable form.
- Permit signed-in token reset links while preserving the existing forced-reset
  token. Capture initiating identity before reset; on success for a different ID,
  call existing logout, clear frontend state and navigate to sign-in without
  committing the returned identity. Reset success and unconfirmed logout are
  separate messages. No logout on failed reset and no onboarding for ordinary
  email/cross-account resets. Keep forced-reset and backend same-user contracts.
  Unknown frontend identity does not prove no browser cookie session: successful
  ordinary email reset explicitly logs out that unknown session too. Invalid-link
  views offer explicit logout to signed-in/forced-reset visitors before anonymous
  recovery; abandon the forced-reset marker only when that action is chosen.

- Restore visible controls and route overrides before the first Devices, Device Log, Messaging or Push search. Enter submits immediately and supersedes the pending debounce. Reset pagination on a new search; retry an empty out-of-range page at most once. Reapply the facade sort when rebuilding columns and reset it on customer switches.
- Enrollment uses the Devices search limit too. Use the filtered total for counts and follow bounded pages for lists. Use the first ID returned by the conditional bulk write for enrollment, since devices can report during pagination. Check application status before normalizing results or closing a dialog. Keep rejected drafts editable and block duplicate submissions while pending.

- Use `UserStateService.session` for customer-bound results. Check a customer switch with the same user ID and a response that arrives after logout. On Devices, scope saved filters by customer and user. Pause automatic refresh while hidden, resume once when stale, and never replace a newer search with a silent refresh. Keep selected IDs only for rows still visible after refresh; clear the selection on a new search.

- `App.ngOnInit()` must emit `isAuthenticated.next(false)` if initial authentication fails (preventing deadlocked guards), while catching errors from secondary calls (`fetchSettings`, `fetchStorageLimit`) individually so an authenticated user is not logged out on transient errors. Avoid duplicate boot `GET users/current` calls (e.g., in `UserStateService` constructor).
- Clear cached user/tenant state in **every** root singleton (`AuthService`, `UserStateService`, `PluginsStateService`, `LicenseService`, `UsersFacadeService`, `ConfigurationsOptionsService`, `GroupsOptionsService`, and all feature facades such as `GroupFacadeService`, `IconFacadeService`, `RoleFacadeService`, `FilesFacadeService`, `LicensesRestService`, `ApplicationFacadeService`, `VersionFacadeService`, `ConfigurationsFacadeService`, `ConfigurationDetailsFacadeService`) via `linkedSignal({ source: this.session, ... })` on logout, 403 session expiry, and user/customer impersonation — and never permanently cache transient HTTP/403 errors via `shareReplay(1)`. Distinguish permission-denied 403s (`X-HMDM-Permission-Denied`) on export endpoints from session expiry in `responseInterceptor` and still surface the permission error toast in `responseAlertInterceptor`.
- Guards must never hang on `filter(Boolean)` when `isAuthenticated` is `false`; always `take(1)` (including `isAnonymousGuard`) and return a `UrlTree` redirect (preserving `returnUrl` or pending password-reset `?token=`).
- Keep `hasPermissionGuard` on core routes in `app.routes.ts` aligned with `SIDE_MENU_TREE` and backend REST permissions (including `/home/alerts` -> `alerts`, and gating `menu.settings` children individually rather than hiding `settings/plugins` behind `settings`).
- `HasPermissionDirective` must check `viewContainer.length === 0` before `createEmbeddedView` so `currentUser` updates never duplicate DOM nodes.

## WebSockets, URLs, zone performance & hygiene

- Resolve WebSocket URLs against `document.baseURI` (never relative `'ws/alerts'`), guard alert WS connections with `hasPermission('alerts')`, handle errors, and reconnect on impersonation.
- Support standalone plugin WARs and non-ROOT context paths: route plugin URLs (including 2FA QR) through `baseUrlInterceptor` / `__DYNPLUGINS__`, and wrap dynamic URL path/query segments in `encodeURIComponent` / `HttpParams`. Guard `JSON.parse` on raw XHR uploaders (or use `HttpClient`).
- Run global DOM listeners and timers (`IdleService`, `VersionCheckerService`) inside `NgZone.runOutsideAngular()`, use passive scroll/touch listeners and remaining-time `setTimeout` instead of fixed polling intervals, unsubscribe prior listeners before re-initializing, and tear down on logout/destroy.
- Keep `federation.config.mjs`, `tsconfig.federation.json`, and Angular/Native Federation versions aligned across `core`, `hmdm-ui-kit`, all 6 plugins, and `plugin-dev/templates/simple` — never add `'rxjs/webSocket'` to `core/federation.config.mjs`'s `skip` list because `PushMessagesService` imports it at runtime. Memoize `hmdm-table` cell-renderer inputs and prefer `OnPush` + signals for new components.
- Avoid duplicating shared services/types between `projects/core` and `projects/hmdm-ui-kit`, and keep production code free of debug `console.log` statements.

## Plugin searches

Configuration details, selected applications, picker catalog and version cache
belong to the same editor/session generation. Existing configurations require
successful details and assignments loads before Save; new editors explicitly
start with ready empty assignments. Ignore old load/save results after navigation
or identity changes and retain edits made while a save was pending. Scope plugin
settings facades to the page, cancel destroyed reads, and block Save after failed
loading. A creation response must retain its assigned ID even with newer edits;
do not reload assignments over that draft. Reset the loading flag for ready empty
new editors after cancellation. Exercise a same-user customer switch and a late
mutation response too.

Keep the active request scoped to the page. Cancel superseded reads and pending debounces on teardown. Check the application status before accessing page data. Test with a delayed first response, a restored filter and a route override. Device Log should issue one initial request and skip hidden or overlapping refreshes. In Device Info, clearing the selection must cancel the request and clear the old details.

## Plugins & intentionally omitted v7 pages

- `PluginsStateService` owns per-customer active/available plugin state (with request coalescing, generation counter, and automatic reset on logout / 403 / save).
- Keep `ActionsCell` plugin filtering aligned with `isPluginValidGuard`.
- On upgrades, compare active registrations, customer availability and loaded federation manifests. Test a missing embedded plugin and a deployed standalone plugin. Preserve disabled IDs when saving plugin preferences.
- `settings/plugins` and `updates/` are supported; legacy `settings/design` is intentionally omitted in v7.
- Plugin settings forms (e.g., `devicelog` log retention days) must validate positive inputs (`Validators.min(1)`), check `res?.status === 'OK'`, and emit user feedback via `SnackBarService` from `hmdm-ui-kit`.

## UI layout & data-display contracts

- Always import `SnackBarService`, `THttpResponse`, `THttpPageableRequest`, `THttpSortableRequest`, and `TToFormGroup` from `hmdm-ui-kit` (never duplicate them in `core`).
- Maintain the full-height flex chain (`display: flex; flex-direction: column; flex: 1; min-height: 0; height: 100%`) across `core-index-main`, `core-wrapper`, `mat-tab-group` wrappers, and every plugin root `app.scss` + table page `:host` so data tables scroll inside `hmdm-table > .table-container` rather than clipping or collapsing viewport height.
- In `hmdm-table`, use nullish coalescing (`?? ''`) rather than `|| ''` so `0` and `false` values never render blank; resolve dot-path fields in `getCellRendererInputs()` via `getNestedValue`; compute `DatetimeCell` / `StatusCellRenderer` values reactively via `computed()` so silent refreshes update cells; constrain icon/status columns with `width`/`maxWidth` and `headerAlign: 'center'`; keep `@include mat.icon-button-density(-3);` scoped inside `.mat-mdc-table` so rows with action buttons match `40px` text-only rows; guard `SizeCell` against `null`/`undefined`.
- For upload progress, verify the actual Angular HTTP backend emits `UploadProgress` events. Use XHR-backed `HttpClient` with interceptors for these requests. Fetch ignores upload progress with `reportProgress`.
- Rendering & thermal hygiene: avoid `backdrop-filter` over animated spinners, cap Chart.js `devicePixelRatio` (`<= 2`) and respect `prefers-reduced-motion`, lazy-provide Chart.js on the `dashboard` route, run global `document:click` listeners outside `NgZone`, debounce persisted control writes, and self-host all fonts (never load Google Fonts CDN in plugins).
- Preserve backend-supplied configuration/device metadata before UI normalization (e.g., keep `requiredLauncherVersion` alongside installed `launcherVersion`, map `passwordMode: null <-> 'any'`, and preserve `newDeviceConfigurationId` / `newDeviceGroupId` when saving General Settings).
- Guard assignment/edit dialogs against saving before initial data finishes loading or after a load error, and verify `response.status === 'OK'` in service mutations so HTTP 200 `{ status: 'ERROR' }` payloads never close dialogs as successful saves.
- Keep installation status filter values uppercase (`SUCCESS`, `VERSION_MISMATCH`, `FAILURE`) to match `DeviceApplicationsStatus`, and align client-side version/split-APK checks (`isVersionUpToDate`, `url || urlArm64 || urlArmeabi`) with `DeviceStatusService`.
- Keep navigation context in `core-header` breadcrumbs (including dynamic entity names such as `Configurations / Details / <name>` and `Devices / Detailed Information / <deviceName>`) instead of duplicating in-page heading bars.
- Settings & Profile forms place the primary Save button in a bottom-left form-aligned footer row (`.settings-actions` / `.card-actions`, no top floating toolbar and no inconsistent `check` icon). Auth pages (`sign-in`, `forgot-password`, `reset-password`, `sign-up`, `sign-up-complete`, `two-factor`) use `gap: 12px` forms and `.auth-actions` (`gap: 8px; margin-top: 4px;`) with `matButton` for secondary links (`Forgot password`, `Back to login`) so height, padding, and line-height stay identical. Dialogs rely on `hmdm-dialog-template`'s `padding: 20px 24px; gap: 16px;` and `12px` action gaps without redundant `margin-top`/`margin-bottom` on content or actions.
- Keep `POST /rest/private/devices/export` aligned with `DEVICE_COLUMNS_DISPLAY`, `UserRoleSettings`, and `Settings.customPropertyName1..3` so exported CSV columns match the visible Devices UI table.
- Set `optimization.fonts: false` in production `esbuild` configs across `core` and all 6 plugins so offline production builds succeed without fetching Google Fonts.

## Frontend build dependencies

After coordinated upgrades, test the shell and generated remotes at ROOT and non-ROOT paths. Check for a single Angular runtime and UI kit. Share runtime entry points only; CDK schematics require Node APIs. Review scoped Rollup and ws overrides when updating lockfiles and remove them when patched versions resolve without them.

Check pnpm overrides and frozen lockfiles across the shell, six remotes and generator. The plugin parent owns the shared Maven build checks. Verify that UI kit changes invalidate consumers and that server cleanup preserves the kit. Profile rendering with representative table sizes before changing existing change detection.

## UI consistency contracts

- **Date/time display**: Use `HMDM_DATETIME_FORMAT` (`'MMM/dd/yy, HH:mm:ss'`, e.g. `Dec/30/26, 21:36:05`) and `HMDM_DATE_FORMAT` (`'MMM/dd/yy'`) from `hmdm-ui-kit` across all tables (`DatetimeCell` defaults to `HMDM_DATETIME_FORMAT`) and `DatePipe` bindings. Do not hardcode per-plugin `timeFormat` strings.
- **Text alignment**: Keep multi-line form descriptions and dialog titles left-aligned so text aligns with inputs and avoids single-word centered orphans; apply `text-wrap: balance` to intentionally centered headings.
- **Plugin i18n in `ConfirmDialog`**: Verify every key passed to `ConfirmDialog` exists in the plugin's `public/i18n/*.json` (or `core`'s shared keys like `button.cancel` / `button.delete`).
