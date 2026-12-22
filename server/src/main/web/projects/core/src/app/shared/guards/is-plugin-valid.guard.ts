import { inject } from '@angular/core';
import { CanMatchFn, Router } from '@angular/router';
import { forkJoin, map, of, switchMap, take } from 'rxjs';
import { LicenseService } from '../../auth/services/license.service';
import { AuthService } from '../services/auth.service';
import { AuthStateService } from '../services/auth-state.service';
import { PluginsStateService, TPluginDTO } from '../services/plugins-state.service';

export function isPluginValidGuard(plugin: TPluginDTO): CanMatchFn {
  return (_, segments) => {
    const licenseService = inject(LicenseService);
    const plugins = inject(PluginsStateService);
    const router = inject(Router);
    const auth = inject(AuthService);
    const authState = inject(AuthStateService);
    const pendingReset = authState.pendingPasswordReset.getValue();
    if (pendingReset) {
      return router.createUrlTree(['/auth/reset-password'], {
        queryParams: { token: pendingReset.token },
      });
    }

    const { identifier } = plugin;
    // canMatch runs before loading the remote and before the parent canActivate.
    const view = segments[2]?.path;
    const extractedUrl = router.currentNavigation()?.extractedUrl;
    const filtered = !!extractedUrl?.queryParams['deviceNumber'];
    const settings = view === 'settings';
    const device = view === 'dynamic' || (!settings && filtered);
    const permission = settings ? plugin.settingsPermission : plugin.functionsPermission;
    const denied = router.createUrlTree(['/home/devices']);

    return authState.isAuthenticated.pipe(
      take(1),
      switchMap((authenticated) => {
        const user = auth.currentUser();
        if (!authenticated || !user) {
          const returnUrl = extractedUrl?.toString();
          return of(
            router.createUrlTree(
              ['/auth/sign-in'],
              returnUrl ? { queryParams: { returnUrl } } : undefined,
            ),
          );
        }
        if (
          (permission && !auth.hasPermission(permission)) ||
          (device &&
            plugin.deviceFunctionsPermission &&
            !auth.hasPermission(plugin.deviceFunctionsPermission)) ||
          (identifier === 'twofactor' && !auth.hasPermission('twofactor_config'))
        ) {
          return of(denied);
        }
        return forkJoin({
          licenses: licenseService.getValidPluginLicenses(),
          available: plugins.loadForUser(user.id, true),
        }).pipe(
          map(({ licenses, available }) => {
            if (!available?.has(identifier)) return denied;
            return licenses[identifier] ? true : router.createUrlTree(['/home/licenses']);
          }),
        );
      }),
    );
  };
}
