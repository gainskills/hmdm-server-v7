import { HttpClient } from '@angular/common/http';
import { inject, signal, WritableSignal } from '@angular/core';
import { catchError, map, of, take } from 'rxjs';
import { THttpResponse } from '../types';
import { TOption } from '../types/option.type';

export class ConfigurationsOptionsService {
  private readonly http = inject(HttpClient);
  private readonly _configurationsOptions: WritableSignal<TOption<number>[]> = signal([]);
  private readonly _configurationsOptionsReadonly = this._configurationsOptions.asReadonly();
  private loaded = false;
  private generation = 0;

  get configurationsOptions() {
    if (!this.loaded) {
      this.loadConfigurationsOptions();
    }
    return this._configurationsOptionsReadonly;
  }

  clear(): void {
    this.generation++;
    this.loaded = false;
    this._configurationsOptions.set([]);
  }

  reload(): void {
    this.generation++;
    this._configurationsOptions.set([]);
    this.loadConfigurationsOptions();
  }

  reloadIfLoaded(): void {
    if (this.loaded) {
      this.reload();
    }
  }

  private loadConfigurationsOptions(): void {
    this.loaded = true;
    const gen = this.generation;
    this.http
      .get<THttpResponse<{ id: number; name: string }[]>>('rest/private/configurations/list')
      .pipe(
        take(1),
        map((response) =>
          (response?.data ?? []).map((configuration) => ({
            value: configuration.id,
            viewValue: configuration.name,
          })),
        ),
        catchError(() => of([])),
      )
      .subscribe((options) => {
        if (gen === this.generation) {
          this._configurationsOptions.set(options);
        }
      });
  }
}
