import { HttpClient } from '@angular/common/http';
import { computed, effect, inject, linkedSignal, untracked } from '@angular/core';
import { TOption } from 'hmdm-ui-kit';
import { catchError, of } from 'rxjs';
import { THttpResponse } from '../types/http-response.type';
import { UserStateService } from './user-state.service';

export abstract class SessionList<T extends { id: number; name: string }> {
  private readonly http = inject(HttpClient);
  private readonly session = inject(UserStateService).session;
  private readonly items = linkedSignal({ source: this.session, computation: (): T[] => [] });
  private generation = 0;

  protected readonly all = this.items.asReadonly();
  protected readonly options = computed<TOption<number>[]>(() =>
    this.items().map(({ id, name }) => ({ value: id, viewValue: name })),
  );

  protected constructor(private readonly url: string) {
    effect(() => {
      if (this.session()) {
        untracked(() => this.fetchAll());
      }
    });
  }

  fetchAll(): void {
    const session = this.session();
    if (!session) return;
    const generation = ++this.generation;
    this.http
      .get<THttpResponse<T[]>>(this.url)
      .pipe(catchError(() => of(null)))
      .subscribe((response) => {
        if (generation === this.generation && session === this.session()) {
          this.items.set(response?.data ?? []);
        }
      });
  }
}
