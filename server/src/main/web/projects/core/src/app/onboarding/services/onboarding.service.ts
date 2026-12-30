import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { MatDialog, THttpResponse } from 'hmdm-ui-kit';
import { catchError, EMPTY, filter, from, map, Observable, take } from 'rxjs';
import { TOnboardingState } from '../types/onboarding-state.type';

// Opens the onboarding wizard at login of a user having no devices
@Injectable({ providedIn: 'root' })
export class OnboardingService {
  private readonly http = inject(HttpClient);
  private readonly dialog = inject(MatDialog);

  // Called after a successful login; the server decides if the wizard is needed
  openWizardIfRequired(): void {
    this.loadState()
      .pipe(
        filter((state) => state.required),
        // Don't bother the user if the state is unknown
        catchError(() => EMPTY),
      )
      .subscribe((state) => this.openDialog(state));
  }

  private loadState(): Observable<TOnboardingState> {
    return this.http
      .get<THttpResponse<TOnboardingState>>('rest/private/onboarding')
      .pipe(
        take(1),
        map((response) => response.data),
        filter(Boolean),
      );
  }

  private openDialog(state: TOnboardingState): void {
    // Loaded on demand: the wizard is rarely used and shouldn't slow down the login page
    from(import('../components/enrollment-wizard/enrollment-wizard')).subscribe({
      next: ({ EnrollmentWizard }) => {
        // Closed by the buttons only: a click outside is likely to be accidental
        this.dialog.open(EnrollmentWizard, {
          data: state,
          disableClose: true,
          width: '720px',
          maxWidth: '95vw',
        });
      },
      error: () => {},
    });
  }

  // The wizard won't be opened at login for this user any more
  complete(): Observable<THttpResponse<null>> {
    return this.http.post<THttpResponse<null>>('rest/private/onboarding/complete', {});
  }
}
