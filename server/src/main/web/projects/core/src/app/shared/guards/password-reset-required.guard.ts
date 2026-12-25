import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { AuthStateService } from '../services/auth-state.service';

export const passwordResetRequiredGuard: CanActivateFn = (route) => {
  const authStateService = inject(AuthStateService);
  const router = inject(Router);

  const hasPendingReset = authStateService.pendingPasswordReset.getValue() !== null;
  const hasToken = !!route.queryParamMap.get('token');

  return hasPendingReset || hasToken ? true : router.createUrlTree(['/auth/sign-in']);
};
