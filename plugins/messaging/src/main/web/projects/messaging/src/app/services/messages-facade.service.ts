import { DestroyRef, inject, Injectable, Signal, signal, WritableSignal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { PageEvent } from 'hmdm-ui-kit';
import { finalize, Subscription, take } from 'rxjs';
import { TMessageDTO } from '../types/message-dto.type';
import { TSearchMessagesFormValue } from '../types/search-messages-form.type';
import { TSearchRequestBody } from '../types/search-request-body.type';
import { MessagesService } from './messages.service';

@Injectable({
  providedIn: 'root',
})
export class MessagesFacadeService {
  private readonly messagesService = inject(MessagesService);
  private readonly _messages: WritableSignal<TMessageDTO[]> = signal([]);
  private readonly _totalItemsCount: WritableSignal<number> = signal(0);

  private searchTerm: string = '';
  private formData: TSearchMessagesFormValue | null = null;
  private pageData: PageEvent = { pageIndex: 0, pageSize: 50, length: 0 };

  readonly isLoadingMessages: WritableSignal<boolean> = signal(false);
  readonly messages: Signal<TMessageDTO[]> = this._messages.asReadonly();
  readonly totalItemsCount: Signal<number> = this._totalItemsCount.asReadonly();

  private readonly destroyRef = inject(DestroyRef);
  private request?: Subscription;

  setFilters(formData: TSearchMessagesFormValue, term: string): void {
    this.searchTerm = term;
    this.formData = formData;
    this.pageData = { pageIndex: 0, pageSize: this.pageData.pageSize, length: 0 };
    this.searchMessages();
  }

  searchMessages(): void {
    this.request?.unsubscribe();
    this.isLoadingMessages.set(true);

    const body: TSearchRequestBody = {
      dateFrom: this.formData?.dateRange?.start || null,
      dateTo: this.formData?.dateRange?.end || null,
      deviceFilter: this.formData?.deviceFilter || '',
      messageFilter: this.searchTerm || '',
      status: this.formData?.status ?? -1,
      pageNum: this.pageData.pageIndex + 1,
      pageSize: this.pageData.pageSize,
      sortValue: 'createTime',
    };

    this.request = this.messagesService
      .search(body)
      .pipe(
        take(1),
        takeUntilDestroyed(this.destroyRef),
        finalize(() => this.isLoadingMessages.set(false)),
      )
      .subscribe({
        next: (response) => {
          this._messages.set(response.items);
          this._totalItemsCount.set(response.totalItemsCount);
        },
        error: () => {},
      });
  }

  updatePage($event: PageEvent): void {
    this.pageData = $event;
    this.searchMessages();
  }
}
