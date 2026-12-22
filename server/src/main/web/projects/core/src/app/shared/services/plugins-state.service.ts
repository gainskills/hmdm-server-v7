import { HttpClient } from '@angular/common/http';
import { computed, inject, Injectable, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { AuthStateService } from './auth-state.service';
import { catchError, map, Observable, of, tap, finalize, shareReplay } from 'rxjs';
import { THttpResponse } from 'hmdm-ui-kit';
import type { TServerPlugin } from '../../../main';

export type TPluginDTO = {
  id: number;
  identifier: string;
  name: string;
  description?: string;
  disabled?: boolean;
  nameLocalizationKey?: string;
  settingsPermission?: string;
  functionsPermission?: string;
  deviceFunctionsPermission?: string;
  enabledForDevice?: boolean;
  hasSettingsPage?: boolean;
  icon?: string;
};

@Injectable({
  providedIn: 'root',
})
export class PluginsStateService {
  private readonly http = inject(HttpClient);

  private readonly _availablePluginIdentifiers = signal<Set<string> | null>(null);
  readonly availablePluginIdentifiers = this._availablePluginIdentifiers.asReadonly();
  readonly availableDevicePlugins = computed(() => {
    const available = this.availablePluginIdentifiers();
    const plugins: TServerPlugin[] = (window as any).__DYNPLUGINS__ ?? [];
    return plugins.filter((plugin) => plugin.enabledForDevice && available?.has(plugin.identifier));
  });

  private generation = 0;
  private loadedForUserId: number | null = null;
  private pending?: Observable<Set<string> | null>;

  constructor() {
    // Session expiry bypasses AuthService.logout(), including when the same user signs back in.
    inject(AuthStateService)
      .isAuthenticated.pipe(takeUntilDestroyed())
      .subscribe((authenticated) => {
        if (!authenticated) this.reset();
      });
  }

  loadForUser(userId: number, refresh = false): Observable<Set<string> | null> {
    if (this.loadedForUserId !== userId) {
      this.reset();
      this.loadedForUserId = userId;
    }
    if (this.pending) return this.pending;
    const cached = untracked(this.availablePluginIdentifiers);
    if (!refresh && cached !== null) return of(cached);
    return this.startRefresh();
  }

  invalidateAndRefresh(): Observable<Set<string> | null> {
    // A save supersedes in-flight reads but does not change the owner of the cache.
    this.invalidateAvailability();
    return this.startRefresh();
  }

  private startRefresh(): Observable<Set<string> | null> {
    const generation = this.generation;
    this.pending = this.refreshAvailablePlugins().pipe(
      finalize(() => {
        if (generation === this.generation) this.pending = undefined;
      }),
      shareReplay({ bufferSize: 1, refCount: true }),
    );
    return this.pending;
  }

  private readPlugins(response: THttpResponse<TPluginDTO[]>): TPluginDTO[] {
    if (
      response?.status !== 'OK' ||
      !Array.isArray(response.data) ||
      !response.data.every((plugin) => Number.isInteger(plugin?.id) && !!plugin.identifier)
    ) {
      throw new Error('Invalid plugin list');
    }
    return response.data;
  }

  getActivePlugins(): Observable<TPluginDTO[]> {
    return this.http
      .get<THttpResponse<TPluginDTO[]>>('rest/private/plugin/main/active')
      .pipe(map(this.readPlugins));
  }

  getAvailablePlugins(): Observable<TPluginDTO[]> {
    const generation = this.generation;
    return this.http.get<THttpResponse<TPluginDTO[]>>('rest/private/plugin/main/available').pipe(
      map(this.readPlugins),
      map((plugins) => {
        if (generation !== this.generation) throw new Error('Plugin state changed during load');
        return plugins;
      }),
      tap({
        next: (plugins) =>
          this._availablePluginIdentifiers.set(new Set(plugins.map((p) => p.identifier))),
        error: () => {
          if (generation === this.generation) this._availablePluginIdentifiers.set(null);
        },
      }),
    );
  }

  saveDisabledPlugins(disabledPluginIds: number[]): Observable<THttpResponse<void>> {
    return this.http.post<THttpResponse<void>>(
      'rest/private/plugin/main/disabled',
      disabledPluginIds,
    );
  }

  refreshAvailablePlugins(): Observable<Set<string> | null> {
    return this.getAvailablePlugins().pipe(
      map(() => this.availablePluginIdentifiers()),
      catchError(() => of(null)),
    );
  }

  reset(): void {
    this.loadedForUserId = null;
    this.invalidateAvailability();
  }

  private invalidateAvailability(): void {
    this.generation++;
    this.pending = undefined;
    this._availablePluginIdentifiers.set(null);
  }
}
