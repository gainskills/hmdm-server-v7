import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { computed, DestroyRef, inject, Injectable, Signal, signal, WritableSignal } from '@angular/core';
import { PageEvent } from 'hmdm-ui-kit';
import { finalize, Observable, of, Subscription, switchMap, take, tap } from 'rxjs';
import { TasksService } from './tasks.service';
import { TSearchTasksRequest } from '../types/search-tasks-request.type';
import { TTaskDTO } from '../types/task-dto.type';

@Injectable({
  providedIn: 'root',
})
export class TasksFacadeService {
  private readonly destroyRef = inject(DestroyRef);
  private request?: Subscription;
  private readonly taskService = inject(TasksService);
  private readonly _tasks: WritableSignal<TTaskDTO[]> = signal([]);
  private readonly _totalItemsCount: WritableSignal<number> = signal(0);

  private searchTerm: string = '';
  private readonly pageData = signal<PageEvent>({ pageIndex: 0, pageSize: 50, length: 0 });

  readonly pageIndex = computed(() => this.pageData().pageIndex);
  private readonly searching = signal(false);
  private readonly deleting = signal(false);
  readonly isLoadingTasks = computed(() => this.searching() || this.deleting());
  readonly tasks: Signal<TTaskDTO[]> = this._tasks.asReadonly();
  readonly totalItemsCount: Signal<number> = this._totalItemsCount.asReadonly();

  setSearchTerm(term: string): void {
    this.searchTerm = term;
    this.pageData.set({ pageIndex: 0, pageSize: this.pageData().pageSize, length: 0 });
    this.searchTasks();
  }

  searchTasks(): void {
    this.request?.unsubscribe();
    this.searching.set(true);

    const body: TSearchTasksRequest = {
      messageFilter: this.searchTerm || '',
      pageNum: this.pageData().pageIndex + 1,
      pageSize: this.pageData().pageSize,
      sortValue: 'date_desc',
    };

    this.request = this.taskService
      .search(body)
      .pipe(
        take(1),
        switchMap(response => {
          const lastPage = Math.max(1, Math.ceil(response.totalItemsCount / body.pageSize));
          if (response.items.length || body.pageNum <= lastPage) return of(response);

          const retry = response.totalItemsCount
            ? this.taskService.search({ ...body, pageNum: lastPage })
            : of(response);
          return retry.pipe(tap(() => this.pageData.update(page => ({ ...page, pageIndex: lastPage - 1 }))));
        }),
        takeUntilDestroyed(this.destroyRef),
        finalize(() => this.searching.set(false)),
      )
      .subscribe({
        next: (response) => {
          this._tasks.set(response.items);
          this._totalItemsCount.set(response.totalItemsCount);
        },
        error: () => {},
      });
  }

  deleteTask(taskId: number): Observable<void> {
    this.deleting.set(true);
    return this.taskService.delete(taskId).pipe(finalize(() => this.deleting.set(false)));
  }

  updatePage($event: PageEvent): void {
    this.pageData.set($event);
    this.searchTasks();
  }
}
