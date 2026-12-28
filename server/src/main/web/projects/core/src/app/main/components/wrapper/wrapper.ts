import {
  Component,
  effect,
  inject,
  OnDestroy,
  OnInit,
  ChangeDetectionStrategy,
} from '@angular/core';
import { MatProgressSpinner } from '@angular/material/progress-spinner';
import { MatSidenavModule } from '@angular/material/sidenav';
import { RouterOutlet } from '@angular/router';
import { catchError, EMPTY, finalize, forkJoin, of, Subscription, take } from 'rxjs';
import { CookieNotice } from '../../../shared/components/cookie-notice/cookie-notice';
import { Header } from '../../../shared/components/header/header';
import { SideMenu } from '../../../shared/components/side-menu/side-menu';
import { AuthService } from '../../../shared/services/auth.service';
import { GlobalLoaderService } from '../../../shared/services/global-loader.service';
import { IdleService } from '../../../shared/services/idle.service';
import { LanguageService } from '../../../shared/services/language.service';
import { SettingsFacadeService } from '../../../shared/services/settings-facade.service';
import { PushMessagesService } from '../../../shared/services/push-messages.service';

@Component({
  selector: 'core-wrapper',
  templateUrl: './wrapper.html',
  styleUrl: './wrapper.scss',
  changeDetection: ChangeDetectionStrategy.Eager,
  imports: [RouterOutlet, MatSidenavModule, SideMenu, Header, MatProgressSpinner, CookieNotice],
})
export class Wrapper implements OnInit, OnDestroy {
  private readonly authService: AuthService = inject(AuthService);
  private readonly languageService: LanguageService = inject(LanguageService);
  private readonly idleService = inject(IdleService);
  private readonly settingsFacadeService = inject(SettingsFacadeService);
  private readonly globalLoaderService = inject(GlobalLoaderService);
  private readonly pushMessagesService = inject(PushMessagesService);

  private wsSubscription?: Subscription;
  private connectedUserKey: string | null = null;

  private readonly DRAWER_STATE_KEY = 'drawerOpened';

  isLoading = this.globalLoaderService.isLoading;
  drawerOpened = localStorage.getItem(this.DRAWER_STATE_KEY) !== 'false';

  constructor() {
    effect(() => {
      const user = this.authService.currentUser();
      const canReceiveAlerts = !!user && this.authService.hasPermission('alerts');
      const userKey = canReceiveAlerts ? `${user.customerId}:${user.id}` : null;

      if (userKey === this.connectedUserKey) {
        return;
      }

      this.wsSubscription?.unsubscribe();
      this.wsSubscription = undefined;
      this.connectedUserKey = userKey;

      if (userKey) {
        this.wsSubscription = this.pushMessagesService
          .listenForPushMessages('ws/alerts')
          .pipe(catchError(() => EMPTY))
          .subscribe();
      }
    });
  }

  onDrawerToggle(opened: boolean): void {
    localStorage.setItem(this.DRAWER_STATE_KEY, String(opened));
  }

  ngOnInit(): void {
    this.idleService.init();

    const needSettings = !this.settingsFacadeService.settings();
    const needAuth = !this.authService.authOptions();
    if (!needSettings && !needAuth) {
      return;
    }

    this.globalLoaderService.show();
    forkJoin({
      settings: needSettings ? this.settingsFacadeService.fetchSettings() : of(void 0),
      auth: needAuth ? this.authService.init() : of(void 0),
    })
      .pipe(
        take(1),
        finalize(() => this.globalLoaderService.hide()),
      )
      .subscribe();
  }

  ngOnDestroy(): void {
    this.wsSubscription?.unsubscribe();
    this.connectedUserKey = null;
  }
}
