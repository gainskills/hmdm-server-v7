import { Component } from '@angular/core';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { Checkbox, DialogBase, DialogTemplate, MatButtonModule, TranslatePipe } from 'hmdm-ui-kit';

// undefined: back to the wizard
export type TOnboardingSkipResult = { dontOpenAgain: boolean } | undefined;

// Confirms closing the onboarding wizard before the configuration is applied
@Component({
  selector: 'core-onboarding-skip-dialog',
  templateUrl: './onboarding-skip-dialog.html',
  styleUrl: './onboarding-skip-dialog.scss',
  imports: [DialogTemplate, TranslatePipe, MatButtonModule, Checkbox, ReactiveFormsModule],
})
export class OnboardingSkipDialog extends DialogBase {
  dontOpenAgain = new FormControl(false, { nonNullable: true });

  override onSave(): void {
    this.dialogRef.close({ dontOpenAgain: this.dontOpenAgain.value });
  }
}
