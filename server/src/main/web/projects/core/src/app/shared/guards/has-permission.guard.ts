import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { map, take } from 'rxjs';
import { AuthService } from '../services/auth.service';
import { AuthStateService } from '../services/auth-state.service';

export function hasPermissionGuard(permission: string): CanActivateFn {
  return (_, state) => {
    const authService = inject(AuthService);
    const authStateService = inject(AuthStateService);
    const router = inject(Router);

    const pendingReset = authStateService.pendingPasswordReset.getValue();
    if (pendingReset) {
      return router.createUrlTree(['/auth/reset-password'], {
        queryParams: { token: pendingReset.token },
      });
    }

    return authStateService.isAuthenticated.pipe(
      take(1),
      map((authenticated) => {
        if (!authenticated) {
          return router.createUrlTree(
            ['/auth/sign-in'],
            state?.url ? { queryParams: { returnUrl: state.url } } : undefined,
          );
        }
        return authService.hasPermission(permission)
          ? true
          : router.createUrlTree(['/home/devices']);
      }),
    );
  };
}
