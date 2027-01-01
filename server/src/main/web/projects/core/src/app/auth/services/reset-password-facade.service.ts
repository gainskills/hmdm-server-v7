import { inject, Injectable } from '@angular/core';
import { Observable, tap } from 'rxjs';
import { SettingsService } from '../../entity/settings/services/settings.service';
import { AuthService } from '../../shared/services/auth.service';
import { OnboardingService } from '../../onboarding/services/onboarding.service';
import { AuthStateService } from '../../shared/services/auth-state.service';

@Injectable({
  providedIn: 'root',
})
export class ResetPasswordFacadeService {
  private readonly settingsService = inject(SettingsService);
  private readonly authService = inject(AuthService);
  private readonly onboardingService = inject(OnboardingService);
  private readonly authState = inject(AuthStateService);

  loadSettings(token: string) {
    return this.settingsService.getPublicPasswordResetSettings(token);
  }

  reset(token: string, newPassword: string): Observable<void> {
    // A forced password change is often the first login: open the onboarding wizard after it too
    const forcedReset = this.authState.pendingPasswordReset.value?.token === token;
    return this.authService
      .resetPassword(token, newPassword)
      .pipe(tap(() => { if (forcedReset) this.onboardingService.openWizardIfRequired(); }));
  }
}
