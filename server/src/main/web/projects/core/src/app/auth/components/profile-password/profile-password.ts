import { Component, inject, ChangeDetectionStrategy } from '@angular/core';
import { ReactiveFormsModule } from '@angular/forms';
import { MatCardModule } from '@angular/material/card';
import { TranslatePipe } from '@ngx-translate/core';
import { BaseComponent, MatButtonModule, TextInputComponent } from 'hmdm-ui-kit';
import { ProfilePasswordFormConfig } from '../../configuration/profile-password-form';
import { ProfileFacadeService } from '../../services/profile-facade.service';

@Component({
  selector: 'core-profile-password',
  templateUrl: './profile-password.html',
  styleUrl: './profile-password.scss',
  changeDetection: ChangeDetectionStrategy.Eager,
  imports: [MatCardModule, TranslatePipe, TextInputComponent, ReactiveFormsModule, MatButtonModule],
})
export class ProfilePassword extends BaseComponent {
  private readonly profilePasswordFormConfig = inject(ProfilePasswordFormConfig);
  private readonly profileFacadeService = inject(ProfileFacadeService);

  formGroup = this.profilePasswordFormConfig.getFormGroup();

  constructor() {
    super();
    this.formGroup.controls.newPassword.valueChanges.pipe(this.untilDestroyed())
      .subscribe(() => this.formGroup.controls.confirm.updateValueAndValidity());
  }

  onSave(): void {
    if (this.formGroup.invalid) {
      this.formGroup.markAllAsTouched();
      return;
    }

    this.profileFacadeService.changePassword(this.formGroup.getRawValue());
  }
}
