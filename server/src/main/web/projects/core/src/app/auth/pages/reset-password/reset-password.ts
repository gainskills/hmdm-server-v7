import { Component, HostListener, inject, OnInit, ChangeDetectionStrategy } from '@angular/core';
import { FormGroup, ReactiveFormsModule } from '@angular/forms';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { BaseComponent, MatButtonModule, TextInputComponent } from 'hmdm-ui-kit';
import { PasswordResetFormConfig } from '../../configuration/password-reset-form.config';
import { ResetPasswordFacadeService } from '../../services/reset-password-facade.service';
import { TPasswordResetForm } from '../../types/password-reset-form.type';
import { InvalidPasswordResetTokenError } from '../../../entity/settings/services/settings.service';
import { finalize, Subscription } from 'rxjs';
import { toSignal } from '@angular/core/rxjs-interop';
import { AuthService } from '../../../shared/services/auth.service';
import { AuthStateService } from '../../../shared/services/auth-state.service';

@Component({
  selector: 'core-reset-password',
  templateUrl: './reset-password.html',
  styleUrl: './reset-password.scss',
  changeDetection: ChangeDetectionStrategy.Eager,
  imports: [
    ReactiveFormsModule,
    TranslatePipe,
    TextInputComponent,
    MatButtonModule,
    MatProgressSpinnerModule,
    RouterLink,
  ],
})
export class ResetPassword extends BaseComponent implements OnInit {
  private readonly formConfig = inject(PasswordResetFormConfig);
  private readonly facade = inject(ResetPasswordFacadeService);
  private readonly route = inject(ActivatedRoute);
  private readonly authService = inject(AuthService);
  private readonly authState = inject(AuthStateService);
  readonly isSignedIn = toSignal(this.authState.isAuthenticated, {initialValue:false});
  readonly pendingReset = toSignal(this.authState.pendingPasswordReset);

  formGroup: FormGroup<TPasswordResetForm> | null = null;
  loadState: 'loading' | 'ready' | 'invalid' | 'failed' = 'loading';
  isSubmitting = false;
  private loadSubscription?: Subscription;
  private confirmSubscription?: Subscription;
  private token = '';

  ngOnInit(): void {
    this.token = this.route.snapshot.queryParamMap.get('token') ?? '';
    this.loadSettings();
  }

  loadSettings(): void {
    this.loadSubscription?.unsubscribe();
    this.confirmSubscription?.unsubscribe();
    this.formGroup = null;
    this.loadState = 'loading';
    this.loadSubscription = this.facade
      .loadSettings(this.token)
      .pipe(this.untilDestroyed())
      .subscribe({
        next: (settings) => {
          this.formGroup = this.formConfig.getFormGroup(settings);
          this.confirmSubscription = this.formGroup.controls.newPassword.valueChanges
            .pipe(this.untilDestroyed())
            .subscribe(() => {
              this.formGroup?.controls.confirm.updateValueAndValidity();
            });
          this.loadState = 'ready';
        },
        error: (error) => {
          this.loadState = error instanceof InvalidPasswordResetTokenError ? 'invalid' : 'failed';
        },
      });
  }

  signOut(): void {
    if (this.isSubmitting) return;
    this.isSubmitting = true;
    this.authState.pendingPasswordReset.next(null);
    this.authService.logout().pipe(finalize(() => this.isSubmitting = false)).subscribe();
  }

  @HostListener('window:beforeunload', ['$event'])
  onBeforeUnload(event: BeforeUnloadEvent): void {
    if (this.formGroup?.dirty) {
      event.preventDefault();
    }
  }

  onSubmit(): void {
    if (this.isSubmitting || this.loadState !== 'ready') return;
    if (!this.formGroup || this.formGroup.invalid) {
      this.formGroup?.markAllAsTouched();
      return;
    }

    const { newPassword } = this.formGroup.getRawValue();

    this.isSubmitting = true;
    this.facade.reset(this.token, newPassword)
      .pipe(this.untilDestroyed(), finalize(() => this.isSubmitting = false)).subscribe({error:()=>{}});
  }
}
