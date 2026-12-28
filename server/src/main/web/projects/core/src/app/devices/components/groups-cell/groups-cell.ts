import { Component, computed, Signal, ChangeDetectionStrategy } from '@angular/core';
import { BaseCellRenderer } from 'hmdm-ui-kit';
import { TDevice } from '../../types/device.type';

@Component({
  selector: 'core-groups-cell',
  changeDetection: ChangeDetectionStrategy.Eager,
  templateUrl: './groups-cell.html',
})
export class GroupsCell extends BaseCellRenderer<TDevice, null> {
  groupNames: Signal<string> = computed(
    () =>
      this.params()
        .data?.groups?.map((group) => group.name)
        .join(', ') ?? '',
  );
}
