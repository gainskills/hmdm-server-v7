import { Component, effect, inject, OnInit, Signal, ChangeDetectionStrategy } from '@angular/core';
import { ReactiveFormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { BaseComponent, RebrandingService, TextInputComponent, TranslatePipe } from 'hmdm-ui-kit';
import { TAuthConfig } from '../../../shared/types/auth-config.type';
import { AuthService } from '../../../shared/services/auth.service';
import { SignInFormConfig } from '../../configuration/sign-in-form.config';
import { TwoFactor } from '../two-factor/two-factor';
import { OnboardingService } from '../../../onboarding/services/onboarding.service';
import { finalize } from 'rxjs';

@Component({
  selector: 'core-sign-in',
  templateUrl: './sign-in.html',
  styleUrl: './sign-in.scss',
  changeDetection: ChangeDetectionStrategy.Eager,
  imports: [
    TextInputComponent,
    RouterLink,
    ReactiveFormsModule,
    TranslatePipe,
    TwoFactor,
    MatButtonModule,
  ],
})
export class SignIn extends BaseComponent implements OnInit {
  private readonly formConfig: SignInFormConfig = inject(SignInFormConfig);
  private readonly authService: AuthService = inject(AuthService);
  private readonly router: Router = inject(Router);
  private readonly route: ActivatedRoute = inject(ActivatedRoute);
  private readonly rebrandingService = inject(RebrandingService);
  private readonly onboardingService = inject(OnboardingService);

  readonly rebranding = this.rebrandingService.rebranding;
  formGroup = this.formConfig.getFormGroup();
  authOptions: Signal<TAuthConfig | null> = this.authService.authOptions;
  public showTwoFactorInput = false;
  public isSetupFlow = false;
  isSubmitting = false;
  isOptionsLoading = false;
  optionsLoadFailed = false;
  mfaExpired = false;

  constructor() {
    super();
    effect(() => {
      if (!this.authService.twoFactorPending() && !this.authService.currentUser() && this.showTwoFactorInput) {
        this.showTwoFactorInput = false;
        this.mfaExpired = true;
      }
    });
  }

  ngOnInit(): void {
    this.loadOptions();
  }

  loadOptions(): void {
    if (this.isOptionsLoading) return;
    this.isOptionsLoading = true;
    this.optionsLoadFailed = false;
    this.authService.loadAuthOptions().pipe(this.untilDestroyed(), finalize(() => this.isOptionsLoading = false))
      .subscribe({ error: () => this.optionsLoadFailed = true });
  }

  onSignIn() {
    if (this.formGroup.invalid || this.isSubmitting || this.isOptionsLoading || this.optionsLoadFailed || !this.authOptions()) return;
    this.isSubmitting = true;
    this.mfaExpired = false;

    this.authService.signIn(this.formGroup.getRawValue())
      .pipe(this.untilDestroyed(), finalize(() => this.isSubmitting = false)).subscribe({ next: (result) => {
      if (!result) return;

      if (result.flow === 'DIRECT') {
        this.navigateToHome();
      } else {
        this.isSetupFlow = result.flow === 'SETUP';
        this.showTwoFactorInput = true;
      }
    }, error: () => {} });
  }

  onTwoFactorSuccess() {
    if (this.authService.currentUser()) {
      this.showTwoFactorInput = false;
      this.navigateToHome();
    }
  }

  private navigateToHome() {
    const returnUrl = this.route.snapshot.queryParams['returnUrl'];
    const safeReturnUrl =
      typeof returnUrl === 'string' && returnUrl.startsWith('/') && !returnUrl.startsWith('//')
        ? returnUrl
        : '/home';
    this.router.navigateByUrl(safeReturnUrl);
    this.onboardingService.openWizardIfRequired();
  }
}
