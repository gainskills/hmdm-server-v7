import { Component, computed, ChangeDetectionStrategy } from '@angular/core';
import { BaseCellRenderer, TranslatePipe } from 'hmdm-ui-kit';
import { TAuditDTO } from '../../types/audit-dto.type';

@Component({
  selector: 'audit-result-cell',
  templateUrl: './audit-result-cell.html',
  styleUrl: './audit-result-cell.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [TranslatePipe],
})
export class AuditResultCell extends BaseCellRenderer<TAuditDTO, number> {
  readonly isSuccess = computed(() => (this.params().data?.errorCode ?? 0) === 0);
}
