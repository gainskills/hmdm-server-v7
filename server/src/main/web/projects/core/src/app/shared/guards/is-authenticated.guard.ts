import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { map, take } from 'rxjs';
import { AuthStateService } from '../services/auth-state.service';

export const isAuthenticatedGuard: CanActivateFn = (route, state) => {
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
    map((authenticated) =>
      authenticated
        ? true
        : router.createUrlTree(['/auth/sign-in'], {
            queryParams: state.url && state.url !== '/' ? { returnUrl: state.url } : undefined,
          }),
    ),
  );
};
