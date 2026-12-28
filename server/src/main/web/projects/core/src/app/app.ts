import {
  Component,
  inject,
  OnInit,
  signal,
  WritableSignal,
  ChangeDetectionStrategy,
} from '@angular/core';
import { MatProgressSpinner } from '@angular/material/progress-spinner';
import { RouterOutlet } from '@angular/router';
import { catchError, finalize, of, switchMap, take } from 'rxjs';
import { AuthService } from './shared/services/auth.service';
import { AuthStateService } from './shared/services/auth-state.service';
import { SettingsFacadeService } from './shared/services/settings-facade.service';
import { VersionCheckerService } from './shared/services/version-checker.service';
import { environment } from '../environments/environment';

@Component({
  selector: 'core-root',
  templateUrl: './app.html',
  styleUrl: './app.scss',
  changeDetection: ChangeDetectionStrategy.Eager,
  imports: [RouterOutlet, MatProgressSpinner],
})
export class App implements OnInit {
  private authService: AuthService = inject(AuthService);
  private readonly authStateService = inject(AuthStateService);
  private readonly settingsFacadeService = inject(SettingsFacadeService);
  private readonly versionCheckerService = inject(VersionCheckerService);

  isLoading: WritableSignal<boolean> = signal(true);

  ngOnInit(): void {
    !environment.development && this.versionCheckerService.startChecking();

    this.authService
      .getCurrentUser()
      .pipe(
        switchMap(() => this.authService.init()),
        switchMap(() =>
          this.settingsFacadeService.fetchSettings().pipe(catchError(() => of(void 0))),
        ),
        switchMap(() =>
          this.settingsFacadeService.fetchStorageLimit().pipe(catchError(() => of(void 0))),
        ),
        catchError(() => {
          if (!this.authService.currentUser()) {
            this.authStateService.isAuthenticated.next(false);
          }
          return of(void 0);
        }),
        take(1),
        finalize(() => {
          this.isLoading.set(false);
        }),
      )
      .subscribe(() => {});
  }
}
