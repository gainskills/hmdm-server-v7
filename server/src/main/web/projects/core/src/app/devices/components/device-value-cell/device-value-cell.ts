import { ChangeDetectionStrategy, Component, computed } from '@angular/core';
import { MatTooltipModule } from '@angular/material/tooltip';
import { BaseCellRenderer } from 'hmdm-ui-kit';
import { TDevice } from '../../types/device.type';

export type TDeviceValueCellResult = {
  text: string;
  tone?: 'mismatch' | 'muted';
  tooltip?: string;
};

@Component({
  selector: 'core-device-value-cell',
  standalone: true,
  imports: [MatTooltipModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<span
    class="device-value"
    [class.device-value--mismatch]="resolved().tone === 'mismatch'"
    [class.device-value--muted]="resolved().tone === 'muted'"
    [matTooltip]="resolved().tooltip || ''"
    [matTooltipDisabled]="!resolved().tooltip"
    >{{ resolved().text }}</span
  >`,
  styles: `
    .device-value--mismatch {
      color: var(--hmdm-danger, #c93b3b);
      font-weight: 500;
    }

    .device-value--muted {
      color: var(--hmdm-ink-muted, #5a6f7b);
    }
  `,
})
export class DeviceValueCell extends BaseCellRenderer<TDevice> {
  readonly resolved = computed<TDeviceValueCellResult>(() => {
    const params = this.params();
    const resolver = params.provided?.['resolve'] as
      | ((data: TDevice) => TDeviceValueCellResult)
      | undefined;

    return resolver ? resolver(params.data) : { text: String(params.value ?? '') };
  });
}
