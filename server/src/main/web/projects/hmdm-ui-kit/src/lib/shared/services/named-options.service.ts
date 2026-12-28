import { HttpClient } from '@angular/common/http';
import { inject, signal, WritableSignal } from '@angular/core';
import { catchError, map, of, take } from 'rxjs';
import { THttpResponse } from '../types';
import { TOption } from '../types/option.type';

export abstract class NamedOptionsService {
  protected abstract readonly url: string;
  private readonly http = inject(HttpClient);
  private readonly _options: WritableSignal<TOption<number>[]> = signal([]);
  private readonly _optionsReadonly = this._options.asReadonly();
  private loaded = false;
  private generation = 0;

  protected get options() {
    if (!this.loaded) {
      this.load();
    }
    return this._optionsReadonly;
  }

  clear(): void {
    this.generation++;
    this.loaded = false;
    this._options.set([]);
  }

  reload(): void {
    this.clear();
    this.load();
  }

  reloadIfLoaded(): void {
    if (this.loaded) {
      this.reload();
    }
  }

  private load(): void {
    this.loaded = true;
    const gen = this.generation;
    this.http
      .get<THttpResponse<{ id: number; name: string }[]>>(this.url)
      .pipe(
        take(1),
        map((response) => (response?.status === 'ERROR' ? null : response?.data)),
        map((data) => data?.map(({ id, name }) => ({ value: id, viewValue: name }))),
        catchError(() => of(null)),
      )
      .subscribe((options) => {
        if (gen === this.generation) {
          this.loaded = options != null;
          this._options.set(options ?? []);
        }
      });
  }
}
