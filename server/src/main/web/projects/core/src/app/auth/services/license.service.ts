import {inject, Injectable, signal} from '@angular/core';
import {HttpClient, HttpContext, HttpHeaders} from '@angular/common/http';
import {TPluginLicenseKey} from '../types/plugin-license-key.type';
import {catchError, EMPTY, filter, forkJoin, map, Observable, of, shareReplay, take, tap, throwError} from 'rxjs';
import {SKIP_ALERT, THttpResponse} from 'hmdm-ui-kit';
import {AuthStateService} from '../../shared/services/auth-state.service';

@Injectable({providedIn: 'root'})
export class LicenseService {
  private readonly http = inject(HttpClient);
  private readonly authStateService = inject(AuthStateService);

  private readonly licenseKeyData = signal<TPluginLicenseKey | null>(null);
  readonly pluginLicenseKeyData = this.licenseKeyData.asReadonly();
  pluginLicenses = signal<Record<string, boolean>>({});

  private licenseKeyGeneration = 0;
  private validPluginLicenses$: Observable<Record<string, boolean>> | null = null;

  private readonly pluginNames: string[] = [];
  private readonly pluginLicenseKeyUrl = 'rest/public/plugin-license/key';

  constructor() {
    this.pluginNames = [
      ...((window as any).__DYNPLUGINS__?.map((plugin: any) => plugin.identifier) ?? [])
    ];
    this.authStateService.isAuthenticated.subscribe((authenticated) => {
      if (!authenticated) {
        this.reset();
      }
    });
  }

  reset(): void {
    this.licenseKeyGeneration++;
    this.validPluginLicenses$ = null;
    this.pluginLicenses.set({});
    this.licenseKeyData.set(null);
  }

  private getLicenseUrlByPlugin(plugin: string): string {
    // The plugin prefix works for plugins built as JAR (served by the core) and as WAR (separate context)
    return `plugins/${plugin}/rest/private/plugin-${plugin}/license`;
  }

  getPluginLicenseKey(): Observable<TPluginLicenseKey> {
    const generation = this.licenseKeyGeneration;
    return this.http.get<THttpResponse<TPluginLicenseKey>>(this.pluginLicenseKeyUrl,
    {
      context: new HttpContext().set(SKIP_ALERT, true),
    }).pipe(
      filter(response => generation === this.licenseKeyGeneration && response.status !== 'ERROR'),
      map(response => response.data),
      tap(data => this.licenseKeyData.set(data)),
      catchError(error => generation === this.licenseKeyGeneration ? throwError(() => error) : EMPTY),
    );
  }

  putPluginLicenseKey(key: string): Observable<TPluginLicenseKey> {
    const headers = new HttpHeaders({ 'Content-Type': 'text/plain' });
    return this.http.put<THttpResponse<TPluginLicenseKey>>(this.pluginLicenseKeyUrl, key, { headers })
      .pipe(map(v => v.data));
  }

  getValidPluginLicenses(): Observable<Record<string, boolean>> {
    if (!this.validPluginLicenses$) {
      if (this.pluginNames.length === 0) {
        this.validPluginLicenses$ = of({}).pipe(
          tap(res => this.pluginLicenses.set(res)),
          shareReplay(1)
        );
        return this.validPluginLicenses$;
      }

      let hadError = false;
      const requests$ = this.pluginNames.map(plugin =>
        this.http.get<THttpResponse<TPluginLicenseKey>>(this.getLicenseUrlByPlugin(plugin)).pipe(
          map(v => ({ plugin, valid: !!v?.data?.valid })),
          catchError(() => {
            hadError = true;
            return of({ plugin, valid: false });
          })
        )
      );

      const request$ = forkJoin(requests$).pipe(
        map(results =>
          results.reduce(
            (acc, curr) =>
              ({ ...acc, [curr.plugin]: curr.valid }), {} as Record<string, boolean>)
        ),
        tap(res => {
          if (this.validPluginLicenses$ !== request$) {
            return;
          }
          this.pluginLicenses.set(res);
          // Do not permanently cache transient HTTP/403 failures as invalid licenses
          if (hadError) {
            this.validPluginLicenses$ = null;
          }
        }),
        shareReplay(1)
      );
      this.validPluginLicenses$ = request$;
    }

    return this.validPluginLicenses$;
  }

  refreshLicenses(): void {
    this.validPluginLicenses$ = null;
    this.getValidPluginLicenses().pipe(take(1)).subscribe();

    this.getPluginLicenseKey().pipe(catchError(() => EMPTY)).subscribe();
  }
}
