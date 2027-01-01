import {
  Component,
  input,
  output,
  inject,
  OnDestroy,
  HostListener,
  computed,
  signal,
  ChangeDetectionStrategy,
} from '@angular/core';
import { AuthService } from '../../../shared/services/auth.service';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { BaseComponent, TextInputComponent } from 'hmdm-ui-kit';
import { TranslatePipe } from '@ngx-translate/core';
import { MatButton } from '@angular/material/button';
import { environment } from '../../../../environments/environment';
import { addPluginPrefix } from '../../../shared/interceptors/base-url.interceptor';
import { finalize } from 'rxjs';

@Component({
  selector: 'core-two-factor',
  templateUrl: './two-factor.html',
  styleUrls: ['./two-factor.scss'],
  changeDetection: ChangeDetectionStrategy.Eager,
  imports: [TextInputComponent, ReactiveFormsModule, TranslatePipe, MatButton],
})
export class TwoFactor extends BaseComponent implements OnDestroy {
  private readonly authService = inject(AuthService);

  baseApiUrl = environment.baseApiUrl;

  isSetup = input(false);
  success = output<void>();
  cancel = output<void>();

  qrTimestamp = signal<number>(Date.now());
  qrFailed = signal(false);
  isSubmitting = false;

  retryQr(): void {
    this.qrTimestamp.update(previous => Math.max(Date.now(), previous + 1));
    this.qrFailed.set(false);
  }

  onCancel(): void {
    this.authService.logout().subscribe();
    this.cancel.emit();
  }
  readonly qrUrl = computed(() => {
    const id = this.authService.pendingUserId();
    if (!id) {
      return '';
    }
    const path = addPluginPrefix(
      `rest/private/plugin-twofactor/qr/${id}?timestampMs=${this.qrTimestamp()}`,
    );
    return `${this.baseApiUrl}${path}`;
  });

  public codeControl = new FormControl('', {
    nonNullable: true,
    validators: [Validators.required, Validators.pattern(/^\d{6}$/)],
  });
  readonly formGroup = new FormGroup({code: this.codeControl});

  @HostListener('window:beforeunload', ['$event'])
  clearSessionOnRefresh($event: any) {
    if (this.authService.getIs2FAPending()) {
      this.authService.logout().subscribe();
    }
  }

  onVerify() {
    if (this.isSubmitting) return;
    if (this.codeControl.invalid) {
      this.codeControl.markAsTouched();
      return;
    }

    this.isSubmitting = true;
    this.authService.verifyTwoFactorCode(this.codeControl.value)
      .pipe(this.untilDestroyed(), finalize(() => this.isSubmitting = false)).subscribe({ next: (response) => {
      if (response.status === 'OK') {
        this.success.emit();
      }
    }, error: () => {} });
  }

  override ngOnDestroy() {
    super.ngOnDestroy();
    if (this.authService.getIs2FAPending()) {
      this.authService.logout().subscribe();
    }
  }
}
