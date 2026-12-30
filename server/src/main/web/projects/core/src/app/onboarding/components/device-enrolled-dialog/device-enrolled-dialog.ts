import { Component, inject } from '@angular/core';
import {
  DialogBase,
  DialogTemplate,
  MAT_DIALOG_DATA,
  MatButtonModule,
  MatIconModule,
  TranslatePipe,
} from 'hmdm-ui-kit';
import { TDevice } from '../../../devices/types/device.type';

// Congratulates on the device enrolled by the onboarding wizard and shows its summary
@Component({
  selector: 'core-device-enrolled-dialog',
  templateUrl: './device-enrolled-dialog.html',
  styleUrl: './device-enrolled-dialog.scss',
  imports: [DialogTemplate, TranslatePipe, MatButtonModule, MatIconModule],
})
export class DeviceEnrolledDialog extends DialogBase {
  readonly device = inject<TDevice>(MAT_DIALOG_DATA);

  // Values not reported by the device are skipped (Android 10+ may hide the IMEI and the serial number)
  readonly summary = [
    { label: 'table.heading.device.device.number', value: this.device.number },
    { label: 'table.heading.device.phone.model', value: this.device.info?.model },
    { label: 'table.heading.device.android.version', value: this.device.androidVersion },
    { label: 'table.heading.device.serial', value: this.device.serial },
    { label: 'table.heading.device.imei', value: this.device.imei },
    { label: 'table.heading.device.configuration', value: this.device.configuration?.name },
  ].filter((item) => !!item.value);

  override onSave(): void {
    this.dialogRef.close();
  }
}
