import { HttpClient } from '@angular/common/http';
import { inject, Injectable, NgZone } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { SwUpdate } from '@angular/service-worker';
import { ConfirmDialog } from 'hmdm-ui-kit';
import { EMPTY, interval, Observable } from 'rxjs';
import { catchError, filter, map, switchMap, take, tap } from 'rxjs/operators';
import { environment } from '../../../environments/environment';
import { THttpResponse } from 'hmdm-ui-kit';

const VERSION_CHECK_INTERVAL: number = 90000; // 1.5 min;

@Injectable({
  providedIn: 'root',
})
export class VersionCheckerService {
  private version: string = environment.version;
  private dialog: MatDialog = inject(MatDialog);
  private readonly ngZone = inject(NgZone);
  private userPreventedReload: boolean = false;

  constructor(
    private http: HttpClient,
    private swUpdate: SwUpdate,
  ) {}

  triggerFirstCheck(): void {
    this.checkVersion()
      .pipe(
        tap((res: { version: string }) => {
          if (res?.version && this.version !== res?.version && !this.userPreventedReload) {
            this.version = res.version;
            this.clearCache();
            this.showPopup();
          }
        }),
        take(1),
      )
      .subscribe();
  }

  public startChecking(): void {
    this.triggerFirstCheck();
    this.ngZone.runOutsideAngular(() => {
      interval(VERSION_CHECK_INTERVAL)
        .pipe(
          filter(() => !this.userPreventedReload && !document.hidden),
          switchMap(() => this.checkVersion()),
          tap((res: { version: string }) => {
            if (res?.version && this.version !== res?.version && !this.userPreventedReload) {
              this.version = res.version;
              this.clearCache();
              this.ngZone.run(() => this.showPopup());
            }
          }),
        )
        .subscribe();
    });
  }

  public showPopup(): void {
    this.dialog
      .open(ConfirmDialog, {
        data: {
          message: 'cache.messageOutdated',
          confirmButtonText: 'cache.reload',
        },
      })
      .afterClosed()
      .pipe(
        take(1),
        tap((res) => {
          if (!res) {
            this.userPreventedReload = true;
          }
        }),
        filter(Boolean),
      )
      .subscribe(() => {
        sessionStorage.clear();
        window.location.reload();
      });
  }

  private checkVersion(): Observable<any> {
    return this.http
      .get<THttpResponse<{ version: string }>>('rest/public/about')
      .pipe(
        map((res: THttpResponse<{ version: string }>) => res.data),
        catchError(() => EMPTY),
      );
  }

  private clearCache(): void {
    if (!this.swUpdate.isEnabled) {
      return;
    }
    this.swUpdate
      .checkForUpdate()
      .then(() => {
        if ('caches' in window) {
          caches.keys().then((cacheNames: string[]) => {
            cacheNames.forEach((cacheName: string) => {
              caches.delete(cacheName);
            });
          });
        }
      })
      .catch(() => {});
  }
}
