import { effect, inject, Injectable, NgZone, OnDestroy } from '@angular/core';
import { SettingsFacadeService } from './settings-facade.service';
import { TSettingsDTO } from '../../entity/settings/types/settings-dto.type';
import { AuthService } from './auth.service';
import { AuthStateService } from './auth-state.service';
import { MatDialog } from '@angular/material/dialog';
import { fromEvent, merge, Subscription } from 'rxjs';
import { throttleTime } from 'rxjs/operators';

@Injectable({
  providedIn: 'root',
})
export class IdleService implements OnDestroy {
  private readonly settingsFacadeService = inject(SettingsFacadeService);
  private readonly authService = inject(AuthService);
  private readonly authStateService = inject(AuthStateService);
  private readonly ngZone = inject(NgZone);
  private readonly dialog: MatDialog = inject(MatDialog);
  private lastActivityTime: number = Date.now();
  private timeoutId: ReturnType<typeof setTimeout> | null = null;
  private activitySubscription: Subscription | null = null;
  private readonly authSubscription: Subscription;

  constructor() {
    this.authSubscription = this.authStateService.isAuthenticated.subscribe((authenticated) => {
      if (!authenticated) {
        this.stop();
      }
    });

    effect(() => {
      const settings = this.settingsFacadeService.settings();
      if (settings && this.activitySubscription) {
        this.setupIdleLogout(settings);
      }
    });
  }

  init(): void {
    this.lastActivityTime = Date.now();
    this.setupActivityListeners();

    const settings = this.settingsFacadeService.settings();
    if (settings) {
      this.setupIdleLogout(settings);
    }
  }

  clearTimeout(): void {
    if (this.timeoutId !== null) {
      clearTimeout(this.timeoutId);
      this.timeoutId = null;
    }
  }

  stop(): void {
    this.clearTimeout();
    if (this.activitySubscription) {
      this.activitySubscription.unsubscribe();
      this.activitySubscription = null;
    }
  }

  private setupIdleLogout(settings: TSettingsDTO): void {
    this.clearTimeout();

    const idleSeconds = Number(settings.idleLogout);
    if (!Number.isFinite(idleSeconds) || idleSeconds <= 0) {
      return;
    }
    const idleTimeout = idleSeconds * 1000;

    const scheduleCheck = (delay: number) => {
      this.timeoutId = setTimeout(() => {
        const remaining = idleTimeout - (Date.now() - this.lastActivityTime);
        if (remaining <= 0) {
          this.stop();
          this.ngZone.run(() => {
            this.dialog.closeAll();
            this.authService.logout().subscribe();
          });
        } else {
          scheduleCheck(remaining);
        }
      }, delay);
    };

    this.ngZone.runOutsideAngular(() => {
      scheduleCheck(Math.max(0, idleTimeout - (Date.now() - this.lastActivityTime)));
    });
  }

  private setupActivityListeners(): void {
    if (this.activitySubscription) {
      this.activitySubscription.unsubscribe();
      this.activitySubscription = null;
    }

    this.ngZone.runOutsideAngular(() => {
      const pageEvents = merge(
        fromEvent(document, 'mousemove'),
        fromEvent(document, 'mousedown'),
        fromEvent(document, 'keydown'),
        fromEvent(document, 'scroll', { passive: true }),
        fromEvent(document, 'touchstart', { passive: true }),
        fromEvent(document, 'click'),
      ).pipe(
        throttleTime(2000),
      );

      this.activitySubscription = pageEvents.subscribe(() => {
        this.registerActivity();
      });
    });
  }

  private registerActivity(): void {
    this.lastActivityTime = Date.now();
  }

  ngOnDestroy(): void {
    this.stop();
    this.authSubscription.unsubscribe();
  }
}
