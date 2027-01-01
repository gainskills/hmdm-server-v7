import {
  HttpClient,
  HttpContext,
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
import { ResetPasswordFacadeService } from '../auth/services/reset-password-facade.service';
import { OnboardingService } from '../onboarding/services/onboarding.service';
import { TranslateService } from '@ngx-translate/core';
import { TUserDTO } from '../entity/user/types/user-dto.type';
import { ConfigurationService } from './services/configuration.service';
import { ConfigurationDetailsFacadeService } from '../configurations/services/configuration-details-facade.service';
import { GroupService } from './services/group.service';
import { FilesOptionsService } from './services/files-options.service';
import { UserStateService } from './services/user-state.service';
import { IdleService } from './services/idle.service';
import { PushMessagesService } from './services/push-messages.service';
import { AlertsConfigFacadeService } from '../alerts/services/alerts-config-facade.service';
import { DevicesFacadeService } from '../devices/services/devices-facade.service';
import { MatDialog } from '@angular/material/dialog';
import { SettingsFacadeService } from './services/settings-facade.service';
import { Users } from '../settings/pages/users/users';
import { UsersFacadeService } from '../settings/services/users-facade.service';
import { UsersDialogService } from '../settings/services/users-dialog.service';
import { CustomersFacadeService } from '../control-panel/services/customers-facade.service';
import { TCustomer } from '../control-panel/types/customer.type';
import { LicenseService } from '../auth/services/license.service';
import {
  ConfigurationsOptionsService,
  GroupsOptionsService,
  SnackBarService,
  SKIP_ALERT,
} from 'hmdm-ui-kit';

@Component({
  imports: [HasPermissionDirective],
  changeDetection: ChangeDetectionStrategy.Eager,
  template: `<span class="perm-item" *hmdmHasPermission="'edit_devices'">Edit</span>`,
})
class PermissionHostComponent {}

describe('Auth identity generations and feedback ownership', () => {
  const user = (id: number) => ({ id, customerId: id, userRole: { permissions: [] } }) as unknown as TUserDTO;
  function setup() {
    const snack = jasmine.createSpyObj<SnackBarService>('snack', ['error', 'success', 'warning']);
    TestBed.configureTestingModule({ providers: [
      provideRouter([]),
      provideHttpClient(withInterceptors([responseInterceptor, responseAlertInterceptor])),
      provideHttpClientTesting(),
      { provide: SnackBarService, useValue: snack },
      { provide: SettingsFacadeService, useValue: { settings: signal(null) } },
      { provide: MatDialog, useValue: { open: () => ({ afterClosed: () => of(true) }) } },
    ] });
    spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
    return { auth: TestBed.inject(AuthService), state: TestBed.inject(AuthStateService),
      users: TestBed.inject(UserStateService), http: TestBed.inject(HttpTestingController), snack };
  }
  for (const transition of ['logout', 'expiry', 'newer read', 'impersonation']) {
    it(`suppresses stale current-user emissions after ${transition}`, () => {
      const f = setup(); const next = jasmine.createSpy('stale navigation');
      f.auth.getCurrentUser().subscribe(next);
      const stale = f.http.expectOne('rest/private/users/current');
      if (transition === 'logout') f.auth.logout().subscribe();
      if (transition === 'expiry') f.state.isAuthenticated.next(false);
      if (transition === 'impersonation') TestBed.inject(UsersFacadeService).impersonateUser(2).subscribe();
      if (transition === 'newer read') {
        f.auth.getCurrentUser().subscribe();
        f.http.expectOne('rest/private/users/current').flush({ status: 'OK', data: user(2) });
      }
      stale.flush({ status: 'OK', data: user(1) });
      expect(next).not.toHaveBeenCalled();
      expect(f.auth.currentUser()?.id ?? null).toBe(transition === 'newer read' ? 2 : null);
      expect(f.users.currentUser()?.id ?? null).toBe(transition === 'newer read' ? 2 : null);
      if (transition === 'logout') f.http.expectOne('rest/public/auth/logout').flush(null);
      if (transition === 'impersonation') f.http.expectOne('rest/private/users/impersonate/2').flush(null);
      f.http.verify();
    });
  }
  it('does not encode or send login credentials before auth options load', async () => {
    const f = setup(); let emitted = false;
    await new Promise<void>((resolve) => f.auth.preparePassword('password').subscribe({ next: () => emitted = true, error: () => resolve(), complete: resolve }));
    expect(emitted).toBeFalse();
    f.auth.loadAuthOptions().subscribe();
    f.http.expectOne('rest/public/auth/options').flush({ status: 'OK', data: { publicKey: '', recover: true, signup: false } });
    expect(await firstValueFrom(f.auth.preparePassword('password'))).toBe('5F4DCC3B5AA765D61D8327DEB882CF99');
    f.http.verify();
  });
  it('uses loaded RSA options for login without changing password-mutation encoding', async () => {
    const f = setup();
    const { default: JSEncrypt } = await import('jsencrypt');
    const recipient = new JSEncrypt({ default_key_size: '2048' });
    f.auth.loadAuthOptions().subscribe();
    f.http.expectOne('rest/public/auth/options').flush({
      status: 'OK', data: { publicKey: recipient.getPublicKey(), recover: true, signup: false },
    });
    const credential = await firstValueFrom(f.auth.preparePassword('synthetic-login-password'));
    expect(recipient.decrypt(credential)).toBe('synthetic-login-password');
    expect(await firstValueFrom(f.auth.hashPasswordMd5('password'))).toBe('5F4DCC3B5AA765D61D8327DEB882CF99');
    f.http.verify();
  }, 20_000);
  for (const kind of ['user', 'customer']) {
    for (const outcome of ['logout', 'success']) {
      it(`scopes ${kind} impersonation completion across ${outcome}`, () => {
        const f = setup();
        const router = TestBed.inject(Router);
        const init = spyOn(f.auth, 'init').and.callThrough();
        f.auth.getCurrentUser().subscribe();
        f.http.expectOne('rest/private/users/current').flush({ status: 'OK', data: user(1) });
        if (kind === 'user') TestBed.inject(UsersDialogService).openImpersonateUser(user(2));
        else TestBed.inject(CustomersFacadeService).loginAsCustomer({ id: 2, name: 'Customer' } as TCustomer);
        const pending = f.http.expectOne(`rest/private/${kind === 'user' ? 'users' : 'customers'}/impersonate/2`);
        if (outcome === 'logout') {
          f.auth.logout().subscribe();
          f.http.expectOne('rest/public/auth/logout').flush(null);
        }
        pending.flush({ status: 'OK', data: user(2) });
        if (outcome === 'success') {
          f.http.expectOne('rest/private/users/current').flush({ status: 'OK', data: user(2) });
          f.http.expectOne('rest/public/auth/options').flush({ status: 'OK', data: { publicKey: '' } });
          expect(f.auth.currentUser()?.id).toBe(2);
          expect(f.users.currentUser()?.id).toBe(2);
          expect(router.navigate).toHaveBeenCalledWith(['/home/devices']);
        } else {
          // Even if the broken continuation starts a refresh, it must not restore identity.
          for (const request of f.http.match('rest/private/users/current')) {
            request.flush({ status: 'OK', data: user(2) });
          }
          for (const request of f.http.match('rest/public/auth/options')) {
            request.flush({ status: 'OK', data: { publicKey: '' } });
          }
          expect(f.auth.currentUser()).toBeNull();
          expect(f.users.currentUser()).toBeNull();
          expect(init).not.toHaveBeenCalled();
          expect(router.navigate).not.toHaveBeenCalledWith(['/home/devices']);
        }
        f.http.verify();
      });
    }
  }
  for (const operation of ['login', 'recover', 'reset']) {
    for (const failure of ['application', '500', 'offline']) {
      it(`shows exactly one ${operation} ${failure} error`, () => {
        const f = setup(); spyOn(f.auth, 'hashPasswordMd5').and.returnValue(of('synthetic'));
        f.auth.loadAuthOptions().subscribe();
        f.http.expectOne('rest/public/auth/options').flush({ status: 'OK', data: { publicKey: '' } });
        const request: Observable<unknown> = operation === 'login' ? f.auth.signIn({ login: 'test', password: 'test' })
          : operation === 'recover' ? f.auth.recoverPassword('test') : f.auth.resetPassword('link','test');
        request.subscribe({ error: () => {} });
        const url = operation === 'login' ? 'rest/public/auth/login'
          : operation === 'recover' ? 'rest/public/passwordReset/recover/test' : 'rest/public/passwordReset/reset';
        const pending = f.http.expectOne(url);
        if (failure === 'application') pending.flush({ status: 'ERROR', message: 'synthetic.error' });
        else if (failure === 'offline') pending.error(new ProgressEvent('error'));
        else pending.flush(null, { status: 500, statusText: 'Server Error' });
        expect(f.snack.error).toHaveBeenCalledTimes(1);
        f.http.verify();
      });
    }
  }
  it('does not revive an MFA challenge when its license response arrives after logout', () => {
    const f=setup(); spyOn(f.auth,'hashPasswordMd5').and.returnValue(of('synthetic'));
    f.auth.loadAuthOptions().subscribe();
    f.http.expectOne('rest/public/auth/options').flush({status:'OK',data:{publicKey:''}});
    const next=jasmine.createSpy('login navigation');
    f.auth.signIn({login:'test',password:'test'}).subscribe(next);
    f.http.expectOne('rest/public/auth/login').flush({status:'OK',data:{...user(7),twoFactor:true}});
    const license=f.http.expectOne('rest/private/plugin-twofactor/license');
    f.auth.logout().subscribe();
    license.flush({status:'OK',data:{valid:true}});
    expect(f.auth.pendingUserId()).toBeNull(); expect(f.auth.getIs2FAPending()).toBeFalse();
    expect(next).not.toHaveBeenCalled();
    f.http.expectOne('rest/public/auth/logout').flush(null); f.http.verify();
  });

  for (const outcome of ['success', 'failed reset', 'failed logout']) {
    it(`explicitly logs out A after reset B: ${outcome}`, () => {
      const f = setup(); spyOn(f.auth,'hashPasswordMd5').and.returnValue(of('synthetic'));
      const wizard = spyOn(TestBed.inject(OnboardingService),'openWizardIfRequired');
      f.auth.getCurrentUser().subscribe();
      f.http.expectOne('rest/private/users/current').flush({status:'OK',data:user(1)});
      f.auth.getCurrentUser().subscribe();
      const stale = f.http.expectOne('rest/private/users/current');
      const done = jasmine.createSpy('reset complete');
      TestBed.inject(ResetPasswordFacadeService).reset('link','new').subscribe(done);
      const reset = f.http.expectOne('rest/public/passwordReset/reset');
      reset.flush({status: outcome === 'failed reset' ? 'ERROR' : 'OK',data:user(2)});
      if(outcome === 'failed reset') {
        f.http.expectNone('rest/public/auth/logout');
        expect(f.auth.currentUser()?.id).toBe(1);
        expect(done).not.toHaveBeenCalled();
      } else {
        const logout = f.http.expectOne('rest/public/auth/logout');
        expect(f.auth.currentUser()).toBeNull();
        stale.flush({status:'OK',data:user(1)});
        if(outcome === 'failed logout') logout.flush(null,{status:500,statusText:'Error'});
        else logout.flush(null);
        expect(f.auth.currentUser()).toBeNull();
        expect(f.users.currentUser()).toBeNull();
        expect(f.snack.success).toHaveBeenCalledOnceWith('success.operation.completed');
        if(outcome === 'failed logout') expect(f.snack.warning).toHaveBeenCalledOnceWith('error.logout.unconfirmed');
        expect(TestBed.inject(Router).navigate).toHaveBeenCalledWith(['/auth/sign-in']);
      }
      if(outcome === 'failed reset') stale.flush({status:'OK',data:user(1)});
      expect(wizard).not.toHaveBeenCalled();
      f.http.verify();
    });
  }

  it('retains the forced-reset onboarding path without a cross-account logout', () => {
    const f=setup(); spyOn(f.auth,'hashPasswordMd5').and.returnValue(of('synthetic'));
    const wizard=spyOn(TestBed.inject(OnboardingService),'openWizardIfRequired');
    f.state.pendingPasswordReset.next({token:'forced'});
    TestBed.inject(ResetPasswordFacadeService).reset('forced','new').subscribe();
    f.http.expectOne('rest/public/passwordReset/reset').flush({status:'OK',data:user(1)});
    f.http.expectNone('rest/public/auth/logout');
    expect(wizard).toHaveBeenCalledTimes(1);
    expect(f.state.pendingPasswordReset.value).toBeNull();
    f.http.verify();
  });

  for (const outcome of ['success', 'failed logout', 'failed reset']) {
    it(`does not mistake a failed boot identity lookup for no browser session: ${outcome}`, () => {
      const f = setup(); spyOn(f.auth, 'hashPasswordMd5').and.returnValue(of('synthetic'));
      f.auth.getCurrentUser().subscribe({ error: () => f.state.isAuthenticated.next(false) });
      f.http.expectOne('rest/private/users/current').flush(null, { status: 500, statusText: 'Error' });
      const done = jasmine.createSpy('reset completion');
      TestBed.inject(ResetPasswordFacadeService).reset('email-link', 'new').subscribe(done);
      f.http.expectOne('rest/public/passwordReset/reset').flush({
        status: outcome === 'failed reset' ? 'ERROR' : 'OK', data: user(2),
      });
      if (outcome === 'failed reset') {
        f.http.expectNone('rest/public/auth/logout');
        expect(done).not.toHaveBeenCalled();
      } else {
        const requests = f.http.match('rest/public/auth/logout');
        expect(requests.length).toBe(1);
        requests.forEach((request) => outcome === 'failed logout'
          ? request.flush(null, { status: 500, statusText: 'Error' }) : request.flush(null));
        expect(done).toHaveBeenCalledTimes(1);
        expect(f.snack.success).toHaveBeenCalledOnceWith('success.operation.completed');
        if (outcome === 'failed logout') expect(f.snack.warning).toHaveBeenCalledOnceWith('error.logout.unconfirmed');
        expect(TestBed.inject(Router).navigate).toHaveBeenCalledWith(['/auth/sign-in']);
      }
      expect(f.auth.currentUser()).toBeNull();
      expect(f.users.currentUser()).toBeNull();
      f.http.verify();
    });
  }

  it('keeps SKIP_ALERT background requests silent and surfaces permission denial', () => {
    const f = setup(); const http = TestBed.inject(HttpClient);
    http.get('background',{ context: new HttpContext().set(SKIP_ALERT,true) }).subscribe({error:()=>{}});
    f.http.expectOne('background').flush(null,{status:500,statusText:'Error'});
    expect(f.snack.error).not.toHaveBeenCalled();
    http.get('denied').subscribe({error:()=>{}});
    f.http.expectOne('denied').flush(null,{status:403,statusText:'Forbidden',headers:{'X-HMDM-Permission-Denied':'1'}});
    expect(f.snack.error).toHaveBeenCalledTimes(1);
    f.http.verify();
  });
});

describe('Frontend security & stability fixes', () => {
  it('keeps the first configuration request and cancels it on a session change', () => {
    TestBed.configureTestingModule({ providers: [
      provideHttpClient(), provideHttpClientTesting(),
      { provide: ConfigurationService, useValue: {} },
      { provide: SnackBarService, useValue: {} },
    ] });
    const users = TestBed.inject(UserStateService);
    users.setCurrentUser({ id: 1, customerId: 1 } as TUserDTO);
    const details = TestBed.inject(ConfigurationDetailsFacadeService);
    details.setCurrentConfigurationId(12);
    const request = TestBed.inject(HttpTestingController).expectOne('rest/private/configurations/12');
    TestBed.tick();
    expect(request.cancelled).toBeFalse();
    users.setCurrentUser(null);
    TestBed.tick();
    expect(request.cancelled).toBeTrue();
    expect(details.configurationId()).toBeNull();
  });

  it('keeps device searches scoped to the latest filter and customer', () => {
    TestBed.configureTestingModule({ providers: [
      provideHttpClient(), provideHttpClientTesting(),
      { provide: GroupService, useValue: {} },
      { provide: ConfigurationService, useValue: {} },
      { provide: SettingsFacadeService, useValue: {} },
      { provide: LicenseService, useValue: {} },
      { provide: MatDialog, useValue: {} },
    ] });
    const users = TestBed.inject(UserStateService);
    const http = TestBed.inject(HttpTestingController);
    const devices = TestBed.inject(DevicesFacadeService);
    const url = 'rest/private/devices/search';
    const response = { status: 'OK', data: { devices: { items: [{ id: 7 }], totalItemsCount: 1 }, configurations: {} } };
    users.setCurrentUser({ id: 1, customerId: 1, userRole: {} } as TUserDTO);
    TestBed.tick();
    devices.searchDevices();
    http.expectOne(url).flush(response);
    expect(devices.data().length).toBe(1);
    devices.silentUpdateDevices();
    const oldPage = http.expectOne(url);
    devices.updateSearchData('new');
    devices.updateFormData({ groupId: 17, configurationId: 23 });
    devices.updatePage({ pageIndex: 3, pageSize: 50, length: 200 });
    expect(oldPage.cancelled).toBeTrue();
    const pending = http.expectOne(url);
    expect(pending.request.body).toEqual(jasmine.objectContaining({
      value: 'new', groupId: 17, configurationId: 23, pageNum: 4,
    }));
    users.setCurrentUser({ id: 1, customerId: 2, userRole: {} } as TUserDTO);
    if (!pending.cancelled) pending.flush(response);
    expect(devices.data()).toEqual([]);
    expect(devices.totalItems()).toBe(0);
    TestBed.tick();
    http.expectNone(url);
    devices.searchDevices();
    const switched = http.expectOne(url);
    expect(switched.request.body.pageNum).toBe(1);
    expect(switched.request.body.value).toBe('');
    expect(switched.request.body.groupId).toBeUndefined();
    expect(switched.request.body.configurationId).toBeUndefined();
    switched.flush(response);
    expect(devices.data().length).toBe(1);
    users.setCurrentUser(null);
    expect(devices.data()).toEqual([]);
    http.verify();
  });

  it('clears alert history on customer changes and ignores late results after logout', () => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), AlertsConfigFacadeService],
    });
    const users = TestBed.inject(UserStateService);
    const alerts = TestBed.inject(AlertsConfigFacadeService);
    const http = TestBed.inject(HttpTestingController);
    const search = () => {
      alerts.getAlerts({ messageFilter: '', pageSize: 10, pageNum: 1, deviceFilter: null,
        dateFrom: null, dateTo: null, severity: 10, sortValue: 'createTime', export: false });
      return http.expectOne('rest/private/alert/search');
    };
    const response = { data: { items: [{ message: 'private' }], totalItemsCount: 1 } };
    users.setCurrentUser({ customerId: 1, id: 1 } as TUserDTO);
    search().flush(response);
    expect(alerts.alerts().length).toBe(1);
    users.setCurrentUser({ customerId: 2, id: 1 } as TUserDTO);
    expect(alerts.alerts()).toEqual([]);
    expect(alerts.totalAlerts()).toBe(0);
    const delayed = search();
    users.setCurrentUser(null);
    if (!delayed.cancelled) delayed.flush(response);
    expect(alerts.alerts()).toEqual([]);
    http.verify();
  });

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
    const uiSnack = jasmine.createSpyObj<SnackBarService>('SnackBarService', [
      'success',
      'warning',
      'error',
      'info',
    ]);
    TestBed.configureTestingModule({
      providers: [{ provide: SnackBarService, useValue: uiSnack }],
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
