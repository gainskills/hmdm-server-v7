import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DestroyRef, inject, Injectable, Signal, signal, WritableSignal } from '@angular/core';
import { FileDownloadService, PageEvent } from 'hmdm-ui-kit';
import { finalize, Subscription, take } from 'rxjs';
import { TLogsDTO } from '../types/logs-dto.type';
import { TSearchLogsFormValue } from '../types/search-logs-form.type';
import { TSearchRequestBody } from '../types/search-logs-request.type';
import { LogsService } from './logs.service';

@Injectable({
  providedIn: 'root',
})
export class LogsFacadeService {
  private readonly destroyRef = inject(DestroyRef);
  private request?: Subscription;
  private readonly logsService = inject(LogsService);
  private readonly fileDownloadService = inject(FileDownloadService);
  private readonly _logs: WritableSignal<TLogsDTO[]> = signal([]);
  private readonly _totalItemsCount: WritableSignal<number> = signal(0);

  private searchTerm: string = '';
  private formData: TSearchLogsFormValue | null = null;
  private pageData: PageEvent = { pageIndex: 0, pageSize: 50, length: 0 };

  readonly isLoadingMessages: WritableSignal<boolean> = signal(false);
  readonly isUpdatingSilently: WritableSignal<boolean> = signal(false);
  readonly logs: Signal<TLogsDTO[]> = this._logs.asReadonly();
  readonly totalItemsCount: Signal<number> = this._totalItemsCount.asReadonly();

  setFilters(formData: TSearchLogsFormValue, term: string): void {
    this.formData = formData;
    this.searchTerm = term;
    this.pageData = { ...this.pageData, pageIndex: 0 };
    this.searchLogs();
  }

  searchLogs(silent = false): void {
    if (silent && this.request && !this.request.closed) return;
    this.request?.unsubscribe();
    const loading = silent ? this.isUpdatingSilently : this.isLoadingMessages;
    loading.set(true);

    this.request = this.logsService
      .search(this.getRequestBody())
      .pipe(
        take(1),
        takeUntilDestroyed(this.destroyRef),
        finalize(() => loading.set(false)),
      )
      .subscribe({
        next: (response) => {
          this._logs.set(response.items);
          this._totalItemsCount.set(response.totalItemsCount);
        },
        error: () => {},
      });
  }

  updatePage($event: PageEvent): void {
    this.pageData = $event;
    this.searchLogs();
  }

  exportLogs(): void {
    const body = this.getRequestBody();

    this.logsService
      .export(body)
      .pipe(take(1))
      .subscribe((content) => {
        this.fileDownloadService.downloadTextFile('logs.txt', content);
      });
  }

  private getRequestBody(): TSearchRequestBody {
    const body: TSearchRequestBody = {
      dateFrom: this.formData?.dateRange?.start || null,
      dateTo: this.formData?.dateRange?.end || null,
      applicationFilter: this.formData?.applicationFilter || '',
      deviceFilter: this.formData?.deviceFilter || '',
      messageFilter: this.searchTerm || '',
      // Default to ALL (-1) to match the form; 0 means NONE and returned nothing on first load
      severity: this.formData?.severity ?? -1,
      pageNum: this.pageData.pageIndex + 1,
      pageSize: this.pageData.pageSize,
      sortValue: 'createTime',
    };

    return body;
  }
}
