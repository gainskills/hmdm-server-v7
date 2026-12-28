import { Component, inject, OnInit, ChangeDetectionStrategy } from '@angular/core';
import { DialogBase, DialogCommonButtons, DialogTemplate, MAT_DIALOG_DATA } from 'hmdm-ui-kit';
import { ConfigurationAppSettingsForm } from '../../../configurations/components/configuration-app-settings-form/configuration-app-settings-form';
import { ConfigurationAppSettingsFormConfig } from '../../../configurations/configs/configuration-app-settings-form.config';
import { TConfigurationAppSettingsFormValue } from '../../../configurations/types/configuration-app-settings-form.type';
import { TAppSettingsDTO } from '../../../entity/configuration/types/app-settings-dto.type';
import { SnackBarService } from '../../../shared/services/snack-bar.service';

export type TDeviceAppSettingDialogData = {
  setting?: TAppSettingsDTO;
  settings: TAppSettingsDTO[];
};

// Adds or edits a single device-level application setting
@Component({
  selector: 'core-device-app-setting-dialog',
  templateUrl: './device-app-setting-dialog.html',
  changeDetection: ChangeDetectionStrategy.Eager,
  imports: [DialogTemplate, DialogCommonButtons, ConfigurationAppSettingsForm],
})
export class DeviceAppSettingDialog extends DialogBase implements OnInit {
  private readonly formConfig = inject(ConfigurationAppSettingsFormConfig);
  private readonly snackBarService = inject(SnackBarService);
  private readonly data: TDeviceAppSettingDialogData = inject(MAT_DIALOG_DATA);

  formGroup = this.formConfig.getFormGroup();

  ngOnInit(): void {
    if (this.data.setting) {
      this.formGroup.patchValue(this.data.setting);
    }
  }

  override onSave(): void {
    const value = this.formGroup.getRawValue();

    if (this.isDuplicateAttribute(value)) {
      this.snackBarService.error('error.duplicate.application.setting');
      return;
    }

    this.dialogRef.close(value);
  }

  private isDuplicateAttribute(value: TConfigurationAppSettingsFormValue): boolean {
    const name = value.name.trim();

    return this.data.settings.some(
      (setting) =>
        setting !== this.data.setting &&
        setting.applicationId === value.applicationId &&
        setting.name.trim() === name,
    );
  }
}
