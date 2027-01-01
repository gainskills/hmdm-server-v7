import { Component, inject, ChangeDetectionStrategy } from '@angular/core';
import { DetailsFacadeService } from '../../services/details-facade.service';
import { DatePipe, NgClass } from '@angular/common';
import { HMDM_DATETIME_FORMAT, TranslatePipe } from 'hmdm-ui-kit';

@Component({
  selector: 'di-latest-dynamic',
  templateUrl: './latest-dynamic.html',
  styleUrl: './latest-dynamic.scss',
  changeDetection: ChangeDetectionStrategy.Eager,
  imports: [DatePipe, NgClass, TranslatePipe],
})
export class LatestDynamic {
  private readonly detailsFacadeService = inject(DetailsFacadeService);

  details = this.detailsFacadeService.details;
  readonly datetimeFormat = HMDM_DATETIME_FORMAT;
}
