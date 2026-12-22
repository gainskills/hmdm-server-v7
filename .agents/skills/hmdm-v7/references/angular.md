# Angular console

## Password encoding contract (`AuthService`)

- `preparePassword()` (RSA-encrypts when `transmit.password=true`, MD5 otherwise) is **only** for `POST /rest/public/auth/login`.
- `hashPasswordMd5()` (uppercase MD5) is for all non-login password mutations (`PasswordResetResource`, `UserResource`, `SignupResource`).
- Never log password form values to `console.log`.

### HTTP/2 & empty-body safety (`responseAlertInterceptor`)

Check numeric status codes (`event instanceof HttpResponse && (event.status < 200 || event.status >= 300 || event.body?.status === 'ERROR')`) with optional chaining `event.body?.message` — never check `event.statusText !== 'OK'` (empty on HTTP/2).

## Auth boot & route guards

- `App.ngOnInit()` must emit `isAuthenticated.next(false)` if initial authentication fails (preventing deadlocked guards), while catching errors from secondary calls (`fetchSettings`, `fetchStorageLimit`) individually so an authenticated user is not logged out on transient errors.
- Guards must never hang on `filter(Boolean)` when `isAuthenticated` is `false`; always `take(1)` and return a `UrlTree` redirect (preserving `returnUrl` or pending password-reset `?token=`).
- Keep `hasPermissionGuard` on core routes in `app.routes.ts` aligned with `SIDE_MENU_TREE` and backend REST permissions.
- `HasPermissionDirective` must check `viewContainer.length === 0` before `createEmbeddedView` so `currentUser` updates never duplicate DOM nodes.

## Plugins & intentionally omitted v7 pages

- `PluginsStateService` owns per-customer active/available plugin state (with request coalescing, generation counter, and automatic reset on logout / 403 / save).
- Keep `ActionsCell` plugin filtering aligned with `isPluginValidGuard`.
- `settings/plugins` and `updates/` are supported; legacy `settings/design` is intentionally omitted in v7.
