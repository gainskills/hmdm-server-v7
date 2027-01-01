import {
  Component,
  inject,
  signal,
  WritableSignal,
  ChangeDetectionStrategy,
} from '@angular/core';
import {
  DialogBase,
  HMDM_DATETIME_FORMAT,
  MAT_DIALOG_DATA,
  DialogTemplate,
  MatButtonModule,
  TranslatePipe,
} from 'hmdm-ui-kit';
import { TAuditDTO } from '../../types/audit-dto.type';
import { DatePipe } from '@angular/common';

@Component({
  selector: 'audit-audit-details-dialog',
  templateUrl: './audit-details-dialog.html',
  styleUrl: './audit-details-dialog.scss',
  changeDetection: ChangeDetectionStrategy.Eager,
  imports: [DialogTemplate, DatePipe, MatButtonModule, TranslatePipe],
})
export class AuditDetailsDialog extends DialogBase {
  data: TAuditDTO = inject(MAT_DIALOG_DATA);
  date: WritableSignal<Date> = signal(new Date(this.data.createTime));
  readonly datetimeFormat = HMDM_DATETIME_FORMAT;
  readonly isSuccess = (this.data.errorCode ?? 0) === 0;
  readonly formattedPayload: string = this.formatPayload(this.data.payload);

  private formatPayload(raw: string | null | undefined): string {
    if (!raw) {
      return '';
    }
    const trimmed = raw.trim();
    if (!trimmed) {
      return '';
    }
    try {
      return JSON.stringify(JSON.parse(trimmed), null, 2);
    } catch {
      return trimmed;
    }
  }

  override onSave(): void {
    // No save action needed for details dialog
  }
}
