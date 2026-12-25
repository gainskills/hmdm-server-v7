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
- Run global DOM listeners and timers (`IdleService`) inside `NgZone.runOutsideAngular()`, unsubscribe prior listeners before re-initializing, and tear down on logout/destroy.
- Avoid duplicating shared services/types between `projects/core` and `projects/hmdm-ui-kit`, and keep production code free of debug `console.log` statements.

## Plugins & intentionally omitted v7 pages

- `PluginsStateService` owns per-customer active/available plugin state (with request coalescing, generation counter, and automatic reset on logout / 403 / save).
- Keep `ActionsCell` plugin filtering aligned with `isPluginValidGuard`.
- `settings/plugins` and `updates/` are supported; legacy `settings/design` is intentionally omitted in v7.
