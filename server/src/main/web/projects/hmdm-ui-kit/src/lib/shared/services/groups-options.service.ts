import { HttpClient } from '@angular/common/http';
import { inject, signal, WritableSignal } from '@angular/core';
import { catchError, map, of, take } from 'rxjs';
import { THttpResponse } from '../types';
import { TOption } from '../types/option.type';

export class GroupsOptionsService {
  private readonly http = inject(HttpClient);
  private readonly _groupsOptions: WritableSignal<TOption<number>[]> = signal([]);
  private readonly _groupsOptionsReadonly = this._groupsOptions.asReadonly();
  private loaded = false;
  private generation = 0;

  get groupsOptions() {
    if (!this.loaded) {
      this.loadGroupsOptions();
    }
    return this._groupsOptionsReadonly;
  }

  clear(): void {
    this.generation++;
    this.loaded = false;
    this._groupsOptions.set([]);
  }

  reload(): void {
    this.generation++;
    this._groupsOptions.set([]);
    this.loadGroupsOptions();
  }

  reloadIfLoaded(): void {
    if (this.loaded) {
      this.reload();
    }
  }

  private loadGroupsOptions(): void {
    this.loaded = true;
    const gen = this.generation;
    this.http
      .get<THttpResponse<{ id: number; name: string }[]>>('rest/private/groups/search')
      .pipe(
        take(1),
        map((response) =>
          (response?.data ?? []).map((group) => ({ value: group.id, viewValue: group.name })),
        ),
        catchError(() => of([])),
      )
      .subscribe((options) => {
        if (gen === this.generation) {
          this._groupsOptions.set(options);
        }
      });
  }
}
