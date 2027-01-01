import { Component, inject, ChangeDetectionStrategy } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MAT_DIALOG_DATA } from '@angular/material/dialog';
import { ConfirmDialog, DialogBase, DialogCommonButtons, DialogTemplate } from 'hmdm-ui-kit';
import { filter, switchMap } from 'rxjs';
import { DevicesService } from '../../../entity/device/services/devices.service';
import { TDeviceFormValue } from '../../types/device-form-value.type';
import { DeviceForm } from '../device-form/device-form';

@Component({
  selector: 'core-devices-form-dialog',
  templateUrl: './devices-form-dialog.html',
  styleUrl: './devices-form-dialog.scss',
  changeDetection: ChangeDetectionStrategy.Eager,
  imports: [DialogTemplate, DeviceForm, MatButtonModule, DialogCommonButtons],
})
export class DevicesFormDialog extends DialogBase {
  private readonly devices = inject(DevicesService);
  initialData = inject(MAT_DIALOG_DATA);
  formData: TDeviceFormValue | null = null;

  onSave(): void {
    if (!this.formData || this.savePending()) return;
    const body = { ...this.formData, groups: this.formData.groups.map(id => ({ id })) };
    const device = this.initialData;
    if (!device) {
      this.submitAndClose(this.devices.createDevice(body));
      return;
    }
    const update = (oldNumber: string | null) => this.devices.updateDevice({ ...body, id: device.id, oldNumber });
    if (!device.oldNumber && body.number !== device.number && device.lastUpdate > 0) {
      const confirmation = this.dialog.open(ConfirmDialog, { data: {
        message: 'form.device.migration.warning', confirmButtonText: 'button.yes', cancelButtonText: 'button.cancel',
      } });
      this.submitAndClose(confirmation.afterClosed().pipe(filter(Boolean), switchMap(() => update(device.number))));
    } else {
      this.submitAndClose(update(device.oldNumber ?? null));
    }
  }

  onFormChange($event: TDeviceFormValue) {
    this.formData = $event;
  }
}
