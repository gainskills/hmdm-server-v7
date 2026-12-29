import {
  Component,
  effect,
  inject,
  OnDestroy,
  OnInit,
  signal,
  ChangeDetectionStrategy,
} from '@angular/core';
import { BreakpointObserver } from '@angular/cdk/layout';
import { toSignal } from '@angular/core/rxjs-interop';
import { MatProgressSpinner } from '@angular/material/progress-spinner';
import { MatSidenavModule } from '@angular/material/sidenav';
import { NavigationEnd, Router, RouterOutlet } from '@angular/router';
import { catchError, EMPTY, filter, finalize, forkJoin, map, of, Subscription, take } from 'rxjs';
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
  private readonly router = inject(Router);

  private wsSubscription?: Subscription;
  private navSubscription?: Subscription;
  private connectedUserKey: string | null = null;

  private readonly DRAWER_STATE_KEY = 'drawerOpened';

  isLoading = this.globalLoaderService.isLoading;
  readonly narrowLayout = toSignal(
    inject(BreakpointObserver).observe('(max-width: 720px)').pipe(map(({ matches }) => matches)),
    { requireSync: true },
  );
  readonly drawerOpened = signal(localStorage.getItem(this.DRAWER_STATE_KEY) !== 'false');
  readonly overlayOpened = signal(false);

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

    this.navSubscription = this.router.events
      .pipe(filter((event) => event instanceof NavigationEnd))
      .subscribe(() => {
        if (this.narrowLayout() && this.overlayOpened()) {
          this.overlayOpened.set(false);
        }
      });
  }

  onDrawerToggle(opened: boolean): void {
    if (this.narrowLayout()) this.overlayOpened.set(opened);
  }

  toggleMenu(): void {
    if (this.narrowLayout()) {
      this.overlayOpened.update((opened) => !opened);
    } else {
      this.drawerOpened.update((opened) => !opened);
      localStorage.setItem(this.DRAWER_STATE_KEY, String(this.drawerOpened()));
    }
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
    this.navSubscription?.unsubscribe();
    this.connectedUserKey = null;
  }
}
