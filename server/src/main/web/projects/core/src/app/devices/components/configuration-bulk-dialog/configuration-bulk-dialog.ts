import { Component, inject, Signal, ChangeDetectionStrategy } from '@angular/core';
import { ReactiveFormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MAT_DIALOG_DATA } from '@angular/material/dialog';
import { DevicesService } from '../../../entity/device/services/devices.service';
import { TranslatePipe } from '@ngx-translate/core';
import { DialogBase, DialogCommonButtons, DialogTemplate, Selector, TOption } from 'hmdm-ui-kit';
import { ConfigurationBulkFormConfig } from '../../configuration/configuration-bulk-form.config';
import { DevicesFacadeService } from '../../services/devices-facade.service';

@Component({
  selector: 'core-configuration-bulk-dialog',
  templateUrl: './configuration-bulk-dialog.html',
  styleUrl: './configuration-bulk-dialog.scss',
  changeDetection: ChangeDetectionStrategy.Eager,
  imports: [
    DialogTemplate,
    Selector,
    ReactiveFormsModule,
    MatButtonModule,
    TranslatePipe,
    DialogCommonButtons,
  ],
})
export class ConfigurationBulkDialog extends DialogBase {
  private readonly ids = inject<number[]>(MAT_DIALOG_DATA);
  private readonly devices = inject(DevicesService);
  private readonly deviceFacadeService = inject(DevicesFacadeService);
  private readonly configurationBulkFormConfig = inject(ConfigurationBulkFormConfig);

  configurationOptions: Signal<TOption<number>[]> = this.deviceFacadeService.configurations;
  formGroup = this.configurationBulkFormConfig.getFormGroup();

  override onSave(): void {
    const { configurationId } = this.formGroup.getRawValue();
    if (configurationId == null) return;
    this.submitAndClose(this.devices.configurationBulk({ ids: this.ids, configurationId }));
  }
}
