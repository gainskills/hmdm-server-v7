import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DestroyRef, inject, Injectable, signal, WritableSignal } from '@angular/core';
import { FileDownloadService, PageEvent, TranslateService } from 'hmdm-ui-kit';
import { finalize, Subscription, take } from 'rxjs';
import { TDetailsDTO } from '../types/details-dto.type';
import { TSearchFormValue } from '../types/search-form.type';
import { DetailsService } from './details.service';
import { TDynamicRequest } from '../types/dynamic-request.type';
import { FieldsSelectionService } from './fields-selection.service';

@Injectable()
export class DetailsFacadeService {
  private readonly destroyRef = inject(DestroyRef);
  private detailsRequest?: Subscription;
  private dynamicRequest?: Subscription;
  private readonly detailsService = inject(DetailsService);
  private readonly fileDownloadService = inject(FileDownloadService);
  private readonly fieldsService = inject(FieldsSelectionService);
  private readonly translateService = inject(TranslateService);
  private readonly _details: WritableSignal<TDetailsDTO | null> = signal(null);
  private readonly _dynamic: WritableSignal<any | null> = signal(null);
  private readonly _dynamicTotalCount: WritableSignal<number> = signal(0);

  private form: TSearchFormValue | null = null;
  private pageData: PageEvent = { pageIndex: 0, pageSize: 50, length: 0 };
  private deviceNumber: string = '';

  readonly isLoadingDetails: WritableSignal<boolean> = signal(false);
  readonly isLoadingDynamic: WritableSignal<boolean> = signal(false);
  readonly details = this._details.asReadonly();
  readonly dynamic = this._dynamic.asReadonly();
  readonly dynamicTotalCount = this._dynamicTotalCount.asReadonly();

  getDetails(deviceNumber: string | null): void {
    this.detailsRequest?.unsubscribe();
    this._details.set(null);
    if (!deviceNumber) return;
    this.isLoadingDetails.set(true);

    this.detailsRequest = this.detailsService
      .getDetails(deviceNumber)
      .pipe(
        take(1),
        takeUntilDestroyed(this.destroyRef),
        finalize(() => this.isLoadingDetails.set(false)),
      )
      .subscribe({
        next: (details) => this._details.set(details),
        error: () => {},
      });
  }

  setDeviceNumber(deviceName: string, initialForm?: TSearchFormValue): void {
    this.deviceNumber = deviceName;
    if (initialForm) {
      this.form = initialForm;
    }
    this.searchDynamic();
  }

  setForm(form: TSearchFormValue): void {
    this.form = form;

    this.pageData = { pageIndex: 0, pageSize: this.pageData.pageSize, length: 0 };
    this.searchDynamic();
  }

  updatePage($event: PageEvent): void {
    this.pageData = $event;
    this.searchDynamic();
  }

  exportLogs(): void {
    this.isLoadingDynamic.set(true);

    const body = this.getBody();

    const keys = Object.keys(this.fieldsService.fieldsSelection());
    const fields = keys.filter((key) => this.fieldsService.fieldsSelection()[key]);
    this.detailsService
      .export({ ...body, fields, locale: this.translateService.getCurrentLang() })
      .pipe(
        take(1),
        takeUntilDestroyed(this.destroyRef),
        finalize(() => this.isLoadingDynamic.set(false)),
      )
      .subscribe({
        next: (content) => {
          this.fileDownloadService.downloadArrayBuffer(`${body.deviceNumber}.csv`, content);
        },
        error: () => {},
      });
  }

  private searchDynamic(): void {
    this.dynamicRequest?.unsubscribe();
    this.isLoadingDynamic.set(true);

    const body = this.getBody();

    this.dynamicRequest = this.detailsService
      .getDynamic(body)
      .pipe(
        take(1),
        takeUntilDestroyed(this.destroyRef),
        finalize(() => this.isLoadingDynamic.set(false)),
      )
      .subscribe({
        next: (res) => {
          this._dynamic.set(res.items);
          this._dynamicTotalCount.set(res.totalItemsCount);
        },
        error: () => {},
      });
  }

  private getBody(): TDynamicRequest {
    let dateTo: Date | undefined;
    if (this.form?.dateRange?.end instanceof Date) {
      dateTo = new Date(this.form.dateRange.end);
      if (this.form.timeTo instanceof Date) {
        dateTo.setHours(this.form.timeTo.getHours(), this.form.timeTo.getMinutes(), 59, 999);
      } else {
        dateTo.setHours(23, 59, 59, 999);
      }
    }

    let dateFrom: Date | undefined;
    if (this.form?.dateRange?.start instanceof Date) {
      dateFrom = new Date(this.form.dateRange.start);
      if (this.form.timeFrom instanceof Date) {
        dateFrom.setHours(this.form.timeFrom.getHours(), this.form.timeFrom.getMinutes(), 0, 0);
      } else {
        dateFrom.setHours(0, 0, 0, 0);
      }
    }

    const interval = this.form?.interval;
    const useFixedInterval = interval != null && interval !== -1;

    return {
      dateFrom: dateFrom?.toISOString(),
      dateTo: dateTo?.toISOString(),
      deviceNumber: this.deviceNumber,
      fixedInterval: useFixedInterval ? interval : -1,
      pageNum: this.pageData.pageIndex + 1,
      pageSize: this.pageData.pageSize,
      useFixedInterval,
    };
  }
}
