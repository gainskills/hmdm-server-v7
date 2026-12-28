import { Component, ChangeDetectionStrategy } from '@angular/core';
import { BaseCellRenderer, MatButtonModule, MatIconModule } from 'hmdm-ui-kit';
import { TAppSettingsDTO } from '../../../entity/configuration/types/app-settings-dto.type';

export type TDeviceAppSettingsActionCellParams = {
  onEdit: (setting: TAppSettingsDTO) => void;
  onDelete: (setting: TAppSettingsDTO) => void;
};

@Component({
  selector: 'core-device-app-settings-action-cell',
  templateUrl: './device-app-settings-action-cell.html',
  styleUrl: './device-app-settings-action-cell.scss',
  changeDetection: ChangeDetectionStrategy.Eager,
  imports: [MatButtonModule, MatIconModule],
})
export class DeviceAppSettingsActionCell extends BaseCellRenderer<
  TAppSettingsDTO,
  TDeviceAppSettingsActionCellParams
> {
  onEditClick(): void {
    this.params().provided.onEdit(this.params().data);
  }

  onDeleteClick(): void {
    this.params().provided.onDelete(this.params().data);
  }
}
