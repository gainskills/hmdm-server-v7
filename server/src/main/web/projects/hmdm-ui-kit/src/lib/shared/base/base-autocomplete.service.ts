import { HttpClient } from '@angular/common/http';
import { DestroyRef, inject, Signal, signal, WritableSignal } from '@angular/core';
import { catchError, map, Observable, of, Subscription, take } from 'rxjs';
import { THttpResponse } from '../types';
import { TOption } from '../types/option.type';

export abstract class BaseAutocompleteService<R> {
  protected readonly http: HttpClient = inject(HttpClient);
  protected readonly _options: WritableSignal<TOption<unknown>[]> = signal([]);
  private searchGeneration = 0;
  private request?: Subscription;

  options: Signal<TOption<unknown>[]> = this._options.asReadonly();

  constructor(
    protected url: string,
    protected opts: {
      valueParam: keyof R | '';
      labelParam: keyof R;
    },
  ) {
    inject(DestroyRef, { optional: true })?.onDestroy(() => this.request?.unsubscribe());
  }

  search(term: string): void {
    const generation = ++this.searchGeneration;
    this.request?.unsubscribe();

    this.request = this.fetchOptions(term)
      .pipe(
        take(1),
        map((res) => this.mapOptions(res)),
        catchError(() => of([])),
      )
      .subscribe((response) => {
        if (generation === this.searchGeneration) {
          this._options.set(response);
        }
      });
  }

  //Can be overriden for custom behaviour
  protected mapOptions(response: R[] | null | undefined): TOption<unknown>[] {
    if (!Array.isArray(response)) {
      return [];
    }

    return response.map((obj) => ({
      value: this.opts.valueParam ? obj[this.opts.valueParam] : obj,
      viewValue: String(obj[this.opts.labelParam]),
    }));
  }

  protected fetchOptions(term: string): Observable<R[]> {
    return this.http.post<THttpResponse<R[]>>(this.url, term).pipe(map((res) => res.data));
  }
}
