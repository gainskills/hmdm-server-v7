import {
  HttpClient,
  HttpResponse,
  provideHttpClient,
  withInterceptors,
  withXhr,
} from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Component, signal, ChangeDetectionStrategy } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import {
  ActivatedRouteSnapshot,
  Router,
  RouterStateSnapshot,
  UrlTree,
  provideRouter,
} from '@angular/router';
import { firstValueFrom, Observable, of } from 'rxjs';
import { HasPermissionDirective } from './directives/has-permission.directive';
import { isAuthenticatedGuard } from './guards/is-authenticated.guard';
import { addPluginPrefix } from './interceptors/base-url.interceptor';
import { responseAlertInterceptor } from './interceptors/response-alert.interceptor';
import { responseInterceptor } from './interceptors/response.interceptor';
import { AuthStateService } from './services/auth-state.service';
import { AuthService } from './services/auth.service';
import { TranslateService } from '@ngx-translate/core';
import { TUserDTO } from '../entity/user/types/user-dto.type';
import { ConfigurationService } from './services/configuration.service';
import { GroupService } from './services/group.service';
import { FilesOptionsService } from './services/files-options.service';
import { UserStateService } from './services/user-state.service';
import { IdleService } from './services/idle.service';
import { PushMessagesService } from './services/push-messages.service';
import { SettingsFacadeService } from './services/settings-facade.service';
import { SnackBarService } from './services/snack-bar.service';
import { Users } from '../settings/pages/users/users';
import { UsersFacadeService } from '../settings/services/users-facade.service';
import { LicenseService } from '../auth/services/license.service';
import {
  ConfigurationsOptionsService,
  GroupsOptionsService,
  SnackBarService as UiKitSnackBarService,
} from 'hmdm-ui-kit';

@Component({
  imports: [HasPermissionDirective],
  changeDetection: ChangeDetectionStrategy.Eager,
  template: `<span class="perm-item" *hmdmHasPermission="'edit_devices'">Edit</span>`,
})
class PermissionHostComponent {}

describe('Frontend security & stability fixes', () => {
  it('does not trigger false error toast on HTTP/2 empty statusText or 204 empty body', () => {
    const snackBar = jasmine.createSpyObj<SnackBarService>('SnackBarService', ['error', 'success']);

    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withXhr(), withInterceptors([responseAlertInterceptor])),
        provideHttpClientTesting(),
        { provide: SnackBarService, useValue: snackBar },
      ],
    });

    const http = TestBed.inject(HttpClient);
    const httpMock = TestBed.inject(HttpTestingController);

    let okResp: unknown;
    http.get('rest/private/test-ok').subscribe((r) => (okResp = r));
    httpMock
      .expectOne('rest/private/test-ok')
      .flush({ status: 'OK', data: 1 }, { status: 200, statusText: '' });
    expect(okResp).toEqual({ status: 'OK', data: 1 });
    expect(snackBar.error).not.toHaveBeenCalled();

    let noContentResp: unknown = 'unset';
    http.delete('rest/private/test-204').subscribe((r) => (noContentResp = r));
    httpMock.expectOne('rest/private/test-204').flush(null, { status: 204, statusText: '' });
    expect(noContentResp).toBeNull();
    expect(snackBar.error).not.toHaveBeenCalled();

    http.get('rest/private/test-err').subscribe();
    httpMock
      .expectOne('rest/private/test-err')
      .flush({ status: 'ERROR', message: 'error.bad' }, { status: 200, statusText: '' });
    expect(snackBar.error).toHaveBeenCalledWith('error.bad');
    httpMock.verify();
  });

  it('does not duplicate embedded views in HasPermissionDirective when currentUser signal updates', () => {
    const currentUser = signal<any>({ id: 1, permissions: ['edit_devices'] });
    const authStub = {
      hasPermission: (p: string) => currentUser()?.permissions?.includes(p) ?? false,
    };

    TestBed.configureTestingModule({
      imports: [PermissionHostComponent],
      providers: [{ provide: AuthService, useValue: authStub }],
    });

    const fixture = TestBed.createComponent(PermissionHostComponent);
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelectorAll('.perm-item').length).toBe(1);

    currentUser.set({ id: 1, name: 'Updated', permissions: ['edit_devices'] });
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelectorAll('.perm-item').length).toBe(1);

    currentUser.set({ id: 1, permissions: [] });
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelectorAll('.perm-item').length).toBe(0);
  });

  it('redirects unauthenticated navigation to /auth/sign-in with returnUrl', async () => {
    TestBed.configureTestingModule({
      providers: [provideRouter([])],
    });
    const authState = TestBed.inject(AuthStateService);
    const router = TestBed.inject(Router);
    authState.isAuthenticated.next(false);

    const result = await TestBed.runInInjectionContext(() => {
      const guardResult = isAuthenticatedGuard(
        {} as ActivatedRouteSnapshot,
        { url: '/home/devices' } as RouterStateSnapshot,
      );
      return firstValueFrom(guardResult instanceof Observable ? guardResult : of(guardResult));
    });

    expect(result instanceof UrlTree).toBeTrue();
    expect(router.serializeUrl(result as UrlTree)).toBe(
      '/auth/sign-in?returnUrl=%2Fhome%2Fdevices',
    );
  });

  it('resolves PushMessagesService WebSocket URL against document.baseURI', () => {
    const uiSnack = jasmine.createSpyObj<UiKitSnackBarService>('SnackBarService', [
      'success',
      'warning',
      'error',
      'info',
    ]);
    TestBed.configureTestingModule({
      providers: [{ provide: UiKitSnackBarService, useValue: uiSnack }],
    });

    const service = TestBed.inject(PushMessagesService);
    const wsUrl = (service as any).getFullWsUrl('ws/alerts');
    expect(wsUrl.startsWith('ws://') || wsUrl.startsWith('wss://')).toBeTrue();
    expect(wsUrl.endsWith('/ws/alerts')).toBeTrue();
    expect(wsUrl).not.toContain('/home/ws/alerts');
  });

  it('resets LicenseService cache on logout/403 and does not cache transient HTTP errors', () => {
    const originalPlugins = (window as any).__DYNPLUGINS__;
    (window as any).__DYNPLUGINS__ = [{ identifier: 'audit' }];
    try {
      TestBed.configureTestingModule({
        providers: [provideHttpClient(withXhr()), provideHttpClientTesting()],
      });
      const licenseService = TestBed.inject(LicenseService);
      const authState = TestBed.inject(AuthStateService);
      const httpMock = TestBed.inject(HttpTestingController);

      // Transient HTTP error should not be cached permanently
      let firstResult: Record<string, boolean> | undefined;
      licenseService.getValidPluginLicenses().subscribe((r) => (firstResult = r));
      httpMock
        .expectOne('plugins/audit/rest/private/plugin-audit/license')
        .flush(null, { status: 500, statusText: 'Server Error' });
      expect(firstResult).toEqual({ audit: false });

      // Next call retries instead of returning stale error fallback
      let secondResult: Record<string, boolean> | undefined;
      licenseService.getValidPluginLicenses().subscribe((r) => (secondResult = r));
      httpMock
        .expectOne('plugins/audit/rest/private/plugin-audit/license')
        .flush({ status: 'OK', data: { valid: true } });
      expect(secondResult).toEqual({ audit: true });

      // Session expiry resets cached license state
      authState.isAuthenticated.next(false);
      expect(licenseService.pluginLicenses()).toEqual({});

      let thirdResult: Record<string, boolean> | undefined;
      licenseService.getValidPluginLicenses().subscribe((r) => (thirdResult = r));
      httpMock
        .expectOne('plugins/audit/rest/private/plugin-audit/license')
        .flush({ status: 'OK', data: { valid: false } });
      expect(thirdResult).toEqual({ audit: false });
      httpMock.verify();
    } finally {
      (window as any).__DYNPLUGINS__ = originalPlugins;
    }
  });

  it('stops IdleService on logout and ignores zero or non-numeric idleLogout values', () => {
    const settingsSignal = signal<any>({ idleLogout: undefined });
    const logoutSpy = jasmine.createSpy('logout').and.returnValue(of(void 0));
    TestBed.configureTestingModule({
      providers: [
        { provide: SettingsFacadeService, useValue: { settings: settingsSignal } },
        { provide: AuthService, useValue: { logout: logoutSpy } },
      ],
    });

    const idleService = TestBed.inject(IdleService);
    const authState = TestBed.inject(AuthStateService);

    idleService.init();
    expect((idleService as any).timeoutId).toBeNull();
    expect((idleService as any).activitySubscription).not.toBeNull();

    // Calling init() again replaces previous subscription instead of leaking
    const firstSub = (idleService as any).activitySubscription;
    idleService.init();
    expect(firstSub.closed).toBeTrue();

    // Setting a valid positive timeout starts the interval, and logout stops everything
    settingsSignal.set({ idleLogout: 60 });
    TestBed.flushEffects();
    expect((idleService as any).timeoutId).not.toBeNull();

    authState.isAuthenticated.next(false);
    expect((idleService as any).timeoutId).toBeNull();
    expect((idleService as any).activitySubscription).toBeNull();
  });

  it('does not fire unauthenticated requests in ConfigurationsOptionsService and GroupsOptionsService constructors', () => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withXhr()),
        provideHttpClientTesting(),
        ConfigurationsOptionsService,
        GroupsOptionsService,
      ],
    });
    const configOpts = TestBed.inject(ConfigurationsOptionsService);
    const groupOpts = TestBed.inject(GroupsOptionsService);
    const httpMock = TestBed.inject(HttpTestingController);

    // Merely injecting the services (e.g. from AuthService on /auth/sign-in) must emit zero HTTP calls
    httpMock.expectNone('rest/private/configurations/list');
    httpMock.expectNone('rest/private/groups/search');

    // First read lazily triggers the HTTP load
    expect(configOpts.configurationsOptions()).toEqual([]);
    httpMock
      .expectOne('rest/private/configurations/list')
      .flush({ status: 'OK', data: [{ id: 1, name: 'Default' }] });
    expect(configOpts.configurationsOptions()).toEqual([{ value: 1, viewValue: 'Default' }]);

    expect(groupOpts.groupsOptions()).toEqual([]);
    httpMock
      .expectOne('rest/private/groups/search')
      .flush({ status: 'OK', data: [{ id: 2, name: 'Group A' }] });
    expect(groupOpts.groupsOptions()).toEqual([{ value: 2, viewValue: 'Group A' }]);

    configOpts.clear();
    groupOpts.clear();
    expect(configOpts.configurationsOptions()).toEqual([]);
    httpMock.expectOne('rest/private/configurations/list').flush({ status: 'OK', data: [] });
    httpMock.verify();
  });

  it('ignores late settings and storage responses after switching customers or logging out', () => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withXhr()),
        provideHttpClientTesting(),
        { provide: TranslateService, useValue: { onLangChange: of(), getCurrentLang: () => 'en' } },
      ],
    });
    const http = TestBed.inject(HttpTestingController);
    const users = TestBed.inject(UserStateService);
    const facade = TestBed.inject(SettingsFacadeService);
    const settings = 'rest/private/settings';
    const limit = 'rest/private/web-ui-files/limit';
    users.setCurrentUser({ customerId: 1, id: 1 } as TUserDTO);
    TestBed.tick();
    facade.fetchSettings().subscribe();
    facade.fetchStorageLimit().subscribe();
    const oldSettings = http.expectOne(settings);
    const oldLimit = http.expectOne(limit);

    users.setCurrentUser({ customerId: 2, id: 1 } as TUserDTO);
    TestBed.tick();
    http.expectOne(settings).flush({ data: { passwordLength: 12 } });
    http.expectOne(limit).flush({ data: { sizeLimit: 100 } });
    oldSettings.flush({ data: { passwordLength: 8 } });
    oldLimit.flush({ data: { sizeLimit: 10 } });
    expect(facade.settings()?.passwordLength).toBe(12);
    expect(facade.storageLimit()?.sizeLimit).toBe(100);

    facade.fetchSettings().subscribe();
    facade.fetchStorageLimit().subscribe();
    users.setCurrentUser(null);
    TestBed.tick();
    http.expectOne(settings).flush({ data: { passwordLength: 12 } });
    http.expectOne(limit).flush({ data: { sizeLimit: 100 } });
    expect(facade.settings()).toBeNull();
    expect(facade.storageLimit()).toBeNull();
    http.verify();
  });

  it('clears groups and configurations immediately and ignores late refreshes', () => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(withXhr()), provideHttpClientTesting()],
    });
    const http = TestBed.inject(HttpTestingController);
    const users = TestBed.inject(UserStateService);
    const groups = TestBed.inject(GroupService);
    const configs = TestBed.inject(ConfigurationService);
    const pending = () => [
      http.expectOne('rest/private/groups/search'),
      http.expectOne('rest/private/configurations/list'),
    ];
    const refresh = () => {
      groups.fetchAll();
      configs.fetchAll();
      return pending();
    };
    const old = { data: [{ id: 1, name: 'Old' }] };
    const current = { data: [{ id: 2, name: 'Current' }] };
    users.setCurrentUser({ customerId: 1, id: 1 } as TUserDTO);
    TestBed.tick();
    pending().forEach((request) => request.flush(old));
    expect(groups.allGroups()[0].id).toBe(1);
    expect(configs.allConfigurations()[0].id).toBe(1);
    const previous = refresh();

    users.setCurrentUser({ customerId: 2, id: 1 } as TUserDTO);
    expect(groups.allGroups()).toEqual([]);
    expect(configs.allConfigurations()).toEqual([]);
    TestBed.tick();
    const superseded = pending();
    refresh().forEach((request) => request.flush(current));
    previous.forEach((request) => request.flush(old));
    superseded.forEach((request) =>
      request.flush(null, { status: 503, statusText: 'Unavailable' }),
    );
    expect(groups.groupsOptions()).toEqual([{ value: 2, viewValue: 'Current' }]);
    expect(configs.configOptions()).toEqual([{ value: 2, viewValue: 'Current' }]);

    const last = refresh();
    users.setCurrentUser(null);
    TestBed.tick();
    last.forEach((request) => request.flush(current));
    expect(groups.allGroups()).toEqual([]);
    expect(configs.allConfigurations()).toEqual([]);
    http.verify();
  });

  it('loads file options once, retries failures and ignores a superseded request', () => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(withXhr()), provideHttpClientTesting()],
    });
    const http = TestBed.inject(HttpTestingController);
    const users = TestBed.inject(UserStateService);
    users.setCurrentUser({ customerId: 1, id: 1 } as TUserDTO);
    const files = TestBed.inject(FilesOptionsService);
    const url = 'rest/private/web-ui-files/search';
    expect(files.filesOptions()).toEqual([]);
    TestBed.tick();
    http.expectOne(url).flush(null, { status: 503, statusText: 'Unavailable' });
    expect(files.filesOptions()).toEqual([]);
    http.expectOne(url).flush({ status: 'ERROR' });
    expect(files.filesOptions()).toEqual([]);
    const stale = http.expectOne(url);
    files.searchFiles();
    http.expectOne(url).flush({ data: [{ id: 2, description: 'Current' }] });
    stale.flush(null, { status: 503, statusText: 'Unavailable' });
    expect(files.filesOptions()).toEqual([{ value: 2, viewValue: 'Current' }]);

    files.searchFiles();
    const previous = http.expectOne(url);
    users.setCurrentUser({ customerId: 2, id: 1 } as TUserDTO);
    TestBed.tick();
    expect(files.filesOptions()).toEqual([]);
    http.expectOne(url).flush({ data: [{ id: 3, description: 'New' }] });
    previous.flush({ data: [{ id: 2, description: 'Current' }] });
    expect(files.filesOptions()).toEqual([{ value: 3, viewValue: 'New' }]);
    users.setCurrentUser(null);
    TestBed.tick();
    expect(files.filesOptions()).toEqual([]);
    http.verify();
  });

  it('retries failed options on next access without invalidating a newer load', () => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withXhr()),
        provideHttpClientTesting(),
        ConfigurationsOptionsService,
        GroupsOptionsService,
      ],
    });
    const http = TestBed.inject(HttpTestingController);
    const groups = TestBed.inject(GroupsOptionsService);
    const configs = TestBed.inject(ConfigurationsOptionsService);
    for (const { service, read, url } of [
      { service: groups, read: () => groups.groupsOptions(), url: 'rest/private/groups/search' },
      {
        service: configs,
        read: () => configs.configurationsOptions(),
        url: 'rest/private/configurations/list',
      },
    ]) {
      expect(read()).toEqual([]);
      const stale = http.expectOne(url);
      service.reload();
      http.expectOne(url).flush(null, { status: 503, statusText: 'Unavailable' });
      expect(read()).toEqual([]);
      http.expectOne(url).flush({ status: 'ERROR' });
      expect(read()).toEqual([]);
      http.expectOne(url).flush({ status: 'OK', data: [{ id: 1, name: 'Current' }] });
      stale.flush(null, { status: 503, statusText: 'Unavailable' });
      expect(read()).toEqual([{ value: 1, viewValue: 'Current' }]);
    }
    http.verify();
  });

  it('cancels superseded user searches and keeps loading until the latest result', () => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withXhr()),
        provideHttpClientTesting(),
        { provide: AuthService, useValue: {} },
      ],
    });
    const http = TestBed.inject(HttpTestingController);
    const facade = TestBed.inject(UsersFacadeService);
    const page = TestBed.runInInjectionContext(() => new Users());
    facade.searchUsers();
    const first = http.expectOne('rest/private/users/all?filter=');
    facade.updateSearchTerm('new');
    facade.searchUsers();
    expect(first.cancelled).toBeTrue();
    expect(page.isLoadingUsers()).toBeTrue();
    http.expectOne('rest/private/users/all?filter=new').flush({ data: [{ id: 2 }] });
    expect(facade.users().map((user) => user.id)).toEqual([2]);
    expect(page.isLoadingUsers()).toBeFalse();
    http.verify();
  });

  it('clears tenant options once through the authentication event on logout', () => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withXhr()),
        provideHttpClientTesting(),
        provideRouter([]),
        GroupsOptionsService,
        ConfigurationsOptionsService,
      ],
    });
    spyOn(TestBed.inject(Router), 'navigate');
    const groups = spyOn(TestBed.inject(GroupsOptionsService), 'clear');
    const configs = spyOn(TestBed.inject(ConfigurationsOptionsService), 'clear');
    const http = TestBed.inject(HttpTestingController);
    TestBed.inject(AuthService).logout().subscribe();
    http.expectOne('rest/public/auth/logout').flush(null);
    expect(groups).toHaveBeenCalledTimes(1);
    expect(configs).toHaveBeenCalledTimes(1);
    http.verify();
  });

  it('prefixes standalone plugin paths via addPluginPrefix for twofactor QR images', () => {
    const originalPlugins = (window as any).__DYNPLUGINS__;
    try {
      (window as any).__DYNPLUGINS__ = [{ identifier: 'twofactor' }];
      expect(addPluginPrefix('rest/private/plugin-twofactor/qr/42?timestampMs=1')).toBe(
        'plugins/twofactor/rest/private/plugin-twofactor/qr/42?timestampMs=1',
      );
      (window as any).__DYNPLUGINS__ = [];
      expect(addPluginPrefix('rest/private/plugin-twofactor/qr/42?timestampMs=1')).toBe(
        'rest/private/plugin-twofactor/qr/42?timestampMs=1',
      );
    } finally {
      (window as any).__DYNPLUGINS__ = originalPlugins;
    }
  });

  it('does not log out authenticated user when 403 carries X-HMDM-Permission-Denied header', () => {
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        provideHttpClient(withXhr(), withInterceptors([responseInterceptor])),
        provideHttpClientTesting(),
      ],
    });
    const http = TestBed.inject(HttpClient);
    const httpMock = TestBed.inject(HttpTestingController);
    const authState = TestBed.inject(AuthStateService);
    const authEvents: boolean[] = [];
    authState.isAuthenticated.subscribe((v) => authEvents.push(v));

    http.post('rest/private/alerts/export', {}).subscribe({ error: () => {} });
    httpMock.expectOne('rest/private/alerts/export').flush(null, {
      status: 403,
      statusText: 'Forbidden',
      headers: { 'X-HMDM-Permission-Denied': '1' },
    });
    expect(authEvents).toEqual([]);

    http.get('rest/private/users/current').subscribe({ error: () => {} });
    httpMock.expectOne('rest/private/users/current').flush(null, {
      status: 403,
      statusText: 'Forbidden',
    });
    expect(authEvents).toEqual([false]);
    httpMock.verify();
  });

  it('ignores a license-key refresh that completes after reset()', () => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(withXhr()), provideHttpClientTesting()],
    });
    const service = TestBed.inject(LicenseService);
    const http = TestBed.inject(HttpTestingController);
    const url = 'rest/public/plugin-license/key';

    service.refreshLicenses();
    const stale = http.expectOne(url);
    service.reset();
    stale.flush({ status: 'OK', data: { id: 1, devices: 5 } });

    expect(service.pluginLicenseKeyData()).toBeNull();
    http.verify();
  });

  it('keeps the current license key when previous-session requests finish', () => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(withXhr()), provideHttpClientTesting()],
    });
    const service = TestBed.inject(LicenseService);
    const http = TestBed.inject(HttpTestingController);
    const url = 'rest/public/plugin-license/key';
    const current = { id: 2, valid: true, expiryDays: -1, devices: 20, purchaseLink: null };
    const oldResponse = jasmine.createSpy('old license response');
    const oldError = jasmine.createSpy('old license error');

    service.getPluginLicenseKey().subscribe(oldResponse);
    const stale = http.expectOne(url);
    service.getPluginLicenseKey().subscribe({ error: oldError });
    const staleFailure = http.expectOne(url);

    service.reset();
    service.getPluginLicenseKey().subscribe();
    http.expectOne(url).flush({ status: 'OK', data: current });
    stale.flush({ status: 'OK', data: { ...current, id: 1 } });
    staleFailure.flush(null, { status: 500, statusText: 'Server Error' });

    expect(oldResponse).not.toHaveBeenCalled();
    expect(oldError).not.toHaveBeenCalled();
    expect(service.pluginLicenseKeyData()).toEqual(current);
    http.verify();
  });

  it('ignores stale in-flight LicenseService response after reset()', () => {
    const originalPlugins = (window as any).__DYNPLUGINS__;
    (window as any).__DYNPLUGINS__ = [{ identifier: 'audit' }];
    try {
      TestBed.configureTestingModule({
        providers: [provideHttpClient(withXhr()), provideHttpClientTesting()],
      });
      const licenseService = TestBed.inject(LicenseService);
      const httpMock = TestBed.inject(HttpTestingController);

      licenseService.getValidPluginLicenses().subscribe();
      const pendingReq = httpMock.expectOne('plugins/audit/rest/private/plugin-audit/license');

      // Reset before previous tenant's response returns
      licenseService.reset();
      pendingReq.flush({ status: 'OK', data: { valid: true } });

      expect(licenseService.pluginLicenses()).toEqual({});
      httpMock.verify();
    } finally {
      (window as any).__DYNPLUGINS__ = originalPlugins;
    }
  });
});
