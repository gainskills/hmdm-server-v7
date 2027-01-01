import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component } from '@angular/core';
import { TranslatePipe } from '@ngx-translate/core';
import { BaseCellRenderer } from '../../base/base-cell-renderer';

export const HMDM_DATETIME_FORMAT = 'MMM/dd/yy, HH:mm:ss';
export const HMDM_DATE_FORMAT = 'MMM/dd/yy';

@Component({
  selector: 'hmdm-datetime-cell',
  templateUrl: './datetime-cell.html',
  styleUrl: './datetime-cell.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DatePipe, TranslatePipe],
})
export class DatetimeCell extends BaseCellRenderer {
  get timeFormat(): string {
    return this.params().provided?.timeFormat || HMDM_DATETIME_FORMAT;
  }
}
