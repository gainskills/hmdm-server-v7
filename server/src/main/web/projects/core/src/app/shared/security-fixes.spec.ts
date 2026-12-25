import { HttpClient, HttpResponse, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Component, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { ActivatedRouteSnapshot, Router, RouterStateSnapshot, UrlTree, provideRouter } from '@angular/router';
import { firstValueFrom, Observable, of } from 'rxjs';
import { HasPermissionDirective } from './directives/has-permission.directive';
import { isAuthenticatedGuard } from './guards/is-authenticated.guard';
import { responseAlertInterceptor } from './interceptors/response-alert.interceptor';
import { AuthStateService } from './services/auth-state.service';
import { AuthService } from './services/auth.service';
import { IdleService } from './services/idle.service';
import { PushMessagesService } from './services/push-messages.service';
import { SettingsFacadeService } from './services/settings-facade.service';
import { SnackBarService } from './services/snack-bar.service';
import { LicenseService } from '../auth/services/license.service';
import { SnackBarService as UiKitSnackBarService } from 'hmdm-ui-kit';

@Component({
  standalone: true,
  imports: [HasPermissionDirective],
  template: `<span class="perm-item" *hmdmHasPermission="'edit_devices'">Edit</span>`,
})
class PermissionHostComponent {}

describe('Frontend security & stability fixes', () => {
  it('does not trigger false error toast on HTTP/2 empty statusText or 204 empty body', () => {
    const snackBar = jasmine.createSpyObj<SnackBarService>('SnackBarService', ['error', 'success']);

    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([responseAlertInterceptor])),
        provideHttpClientTesting(),
        { provide: SnackBarService, useValue: snackBar },
      ],
    });

    const http = TestBed.inject(HttpClient);
    const httpMock = TestBed.inject(HttpTestingController);

    let okResp: unknown;
    http.get('rest/private/test-ok').subscribe((r) => (okResp = r));
    httpMock.expectOne('rest/private/test-ok').flush(
      { status: 'OK', data: 1 },
      { status: 200, statusText: '' },
    );
    expect(okResp).toEqual({ status: 'OK', data: 1 });
    expect(snackBar.error).not.toHaveBeenCalled();

    let noContentResp: unknown = 'unset';
    http.delete('rest/private/test-204').subscribe((r) => (noContentResp = r));
    httpMock.expectOne('rest/private/test-204').flush(null, { status: 204, statusText: '' });
    expect(noContentResp).toBeNull();
    expect(snackBar.error).not.toHaveBeenCalled();

    http.get('rest/private/test-err').subscribe();
    httpMock.expectOne('rest/private/test-err').flush(
      { status: 'ERROR', message: 'error.bad' },
      { status: 200, statusText: '' },
    );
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
    expect(router.serializeUrl(result as UrlTree)).toBe('/auth/sign-in?returnUrl=%2Fhome%2Fdevices');
  });

  it('resolves PushMessagesService WebSocket URL against document.baseURI', () => {
    const uiSnack = jasmine.createSpyObj<UiKitSnackBarService>('SnackBarService', ['success', 'warning', 'error', 'info']);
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
        providers: [provideHttpClient(), provideHttpClientTesting()],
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
});
