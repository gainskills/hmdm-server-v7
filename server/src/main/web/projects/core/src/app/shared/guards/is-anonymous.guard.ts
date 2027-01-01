import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { map, take } from 'rxjs';
import { AuthStateService } from '../services/auth-state.service';

export const isAnonymousGuard: CanActivateFn = (route) => {
  const authStateService = inject(AuthStateService);
  const router = inject(Router);

  const pendingReset = authStateService.pendingPasswordReset.getValue();
  if (pendingReset) {
    // Let passwordResetRequiredGuard handle reset-password only when the token query param is preserved
    if (route.routeConfig?.path === 'reset-password' && route.queryParamMap.get('token') === pendingReset.token) {
      return true;
    }
    return router.createUrlTree(['/auth/reset-password'], {
      queryParams: { token: pendingReset.token },
    });
  }

  if (route.routeConfig?.path === 'reset-password' && route.queryParamMap.get('token')) return true;

  return authStateService.isAuthenticated.pipe(
    take(1),
    map((isAuth) => (!isAuth ? true : router.createUrlTree(['/home']))),
  );
};
