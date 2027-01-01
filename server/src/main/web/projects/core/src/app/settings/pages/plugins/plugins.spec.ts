import { provideHttpClient, withXhr } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import {
  ActivatedRouteSnapshot,
  PartialMatchRouteSnapshot,
  Navigation,
  Router,
  RouterStateSnapshot,
  UrlSegment,
  UrlTree,
  convertToParamMap,
} from '@angular/router';
import { TranslateService } from '@ngx-translate/core';
import { Observable, of } from 'rxjs';
import { LicenseService } from '../../../auth/services/license.service';
import { hasPermissionGuard } from '../../../shared/guards/has-permission.guard';
import { isAnonymousGuard } from '../../../shared/guards/is-anonymous.guard';
import { isAuthenticatedGuard } from '../../../shared/guards/is-authenticated.guard';
import { isPluginValidGuard } from '../../../shared/guards/is-plugin-valid.guard';
import { AuthStateService } from '../../../shared/services/auth-state.service';
import { AuthService } from '../../../shared/services/auth.service';
import { PluginsStateService } from '../../../shared/services/plugins-state.service';
import { SnackBarService } from 'hmdm-ui-kit';
import { PluginsSettings } from './plugins';

describe('Plugin availability', () => {
  const base = 'rest/private/plugin/main/';
  const active = { status: 'OK', data: [{ id: 1, identifier: 'audit', name: 'Audit' }] };
  let http: HttpTestingController;
  let page: PluginsSettings;
  const plugin = {
    ...active.data[0],
    settingsPermission: 'configure',
    functionsPermission: 'view',
    deviceFunctionsPermission: 'device',
  };
  const allowed = new Set<string>();

  function guard(view: string, identifier = 'audit') {
    const segments = ['plugins', identifier, view].map((path) => new UrlSegment(path, {}));
    return TestBed.runInInjectionContext(
      () =>
        isPluginValidGuard({ ...plugin, identifier })({}, segments, {} as PartialMatchRouteSnapshot) as Observable<
          boolean | UrlTree
        >,
    );
  }

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withXhr()),
        provideHttpClientTesting(),
        { provide: TranslateService, useValue: {} },
        { provide: SnackBarService, useValue: { success: jasmine.createSpy('success') } },
        {
          provide: AuthService,
          useValue: {
            currentUser: () => ({ id: 7 }),
            hasPermission: (permission: string) => allowed.has(permission),
          },
        },
        {
          provide: LicenseService,
          useValue: { getValidPluginLicenses: () => of({ audit: true, twofactor: true }) },
        },
      ],
    });
    TestBed.inject(AuthStateService).isAuthenticated.next(true);
    allowed.clear();
    allowed.add('view');
    http = TestBed.inject(HttpTestingController);
    page = TestBed.runInInjectionContext(() => new PluginsSettings());
  });

  afterEach(() => http.verify());

  it('hides absent xtra without losing its disabled preference on save', () => {
    page.ngOnInit();
    http.expectOne(base + 'active').flush({
      status: 'OK', data: [...active.data, { id: 2, identifier: 'xtra', name: 'More Plugins' }],
    });
    http.expectOne(base + 'available').flush(active);
    expect(page.plugins().map(p => p.identifier)).toEqual(['audit']);
    page.onSave();
    const save = http.expectOne(base + 'disabled');
    expect(save.request.body).toEqual([2]);
    save.flush({ status: 'OK' });
    http.expectOne(base + 'available').flush(active);
  });

  it('keeps a loaded More Plugins remote available', () => {
    const original = (window as any).__DYNPLUGINS__;
    try {
      (window as any).__DYNPLUGINS__ = [{ identifier: 'xtra' }];
      page.ngOnInit();
      const result = {status: 'OK', data: [{id: 2, identifier: 'xtra', name: 'More Plugins'}]};
      http.expectOne(base + 'active').flush(result);
      http.expectOne(base + 'available').flush(result);
      expect(page.plugins()[0].enabled).toBeTrue();
    } finally {
      (window as any).__DYNPLUGINS__ = original;
    }
  });

  it('shares the menu request on a direct settings load', () => {
    TestBed.inject(PluginsStateService).loadForUser(7).subscribe();
    page.ngOnInit();
    http.expectOne(base + 'active').flush(active);
    http.expectOne(base + 'available').flush(active);
    expect(page.plugins()[0].enabled).toBeTrue();
  });

  it('blocks saving after a failed request or invalid response and permits a successful reload', () => {
    page.ngOnInit();
    http.expectOne(base + 'active').flush(active);
    http.expectOne(base + 'available').flush({ status: 'ERROR', data: [] });
    page.onSave();
    http.expectNone(base + 'disabled');

    page.loadPlugins();
    http.expectOne(base + 'available').flush(active);
    http.expectOne(base + 'active').flush(null, { status: 500, statusText: 'Failed' });
    page.onSave();
    http.expectNone(base + 'disabled');

    page.loadPlugins();
    http.expectOne(base + 'active').flush(active);
    http.expectOne(base + 'available').flush({ status: 'OK', data: [] });
    page.onSave();
    const save = http.expectOne(base + 'disabled');
    expect(save.request.body).toEqual([1]);
    save.flush({ status: 'OK' });
    expect(TestBed.inject(SnackBarService).success).not.toHaveBeenCalled();
    http.expectOne(base + 'available').flush({ status: 'OK', data: [] });
    expect(TestBed.inject(SnackBarService).success).toHaveBeenCalledOnceWith(
      'success.plugins.disabled',
    );
    expect(page.loaded()).toBeTrue();
  });

  it('denies a licensed route and clears stale menu entries if availability is unknown', () => {
    const state = TestBed.inject(PluginsStateService);
    state.refreshAvailablePlugins().subscribe();
    http.expectOne(base + 'available').flush(active);
    expect(state.availablePluginIdentifiers()?.has('audit')).toBeTrue();
    let result: boolean | UrlTree = true;
    guard('main').subscribe((value) => (result = value));
    http.expectOne(base + 'available').flush({ status: 'ERROR' });
    expect(String(result)).toBe('/home/devices');
    expect(state.availablePluginIdentifiers()).toBeNull();
  });

  it('checks settings, device and main permissions before requesting plugin data', () => {
    guard('settings').subscribe((value) => expect(String(value)).toBe('/home/devices'));
    guard('dynamic').subscribe((value) => expect(String(value)).toBe('/home/devices'));
    allowed.clear();
    allowed.add('configure');
    guard('main').subscribe((value) => expect(String(value)).toBe('/home/devices'));
    http.expectNone(base + 'available');
    guard('settings').subscribe((value) => expect(value).toBeTrue());
    http.expectOne(base + 'available').flush(active);
  });

  it('shares deep-link availability with the menu and ignores late responses after reset', () => {
    const state = TestBed.inject(PluginsStateService);
    guard('main').subscribe((value) => expect(value).toBeTrue());
    state.loadForUser(7).subscribe();
    http.expectOne(base + 'available').flush(active);
    state.loadForUser(7).subscribe((value) => expect(value?.has('audit')).toBeTrue());
    http.expectNone(base + 'available');
    state.loadForUser(8).subscribe();
    expect(state.availablePluginIdentifiers()).toBeNull();
    state.reset();
    http.expectOne(base + 'available').flush(active);
    expect(state.availablePluginIdentifiers()).toBeNull();
  });

  it('fetches fresh availability after a 403 ends the session and the same user signs in', () => {
    const state = TestBed.inject(PluginsStateService);
    const auth = TestBed.inject(AuthStateService).isAuthenticated;
    state.loadForUser(7).subscribe();
    http.expectOne(base + 'available').flush(active);
    expect(state.availablePluginIdentifiers()?.has('audit')).toBeTrue();
    state.loadForUser(7, true).subscribe();
    const stale = http.expectOne(base + 'available');

    auth.next(false);
    expect(state.availablePluginIdentifiers()).toBeNull();
    auth.next(true);
    state.loadForUser(7).subscribe();
    http.expectOne(base + 'available').flush({ status: 'OK', data: [] });
    stale.flush(active);
    expect(state.availablePluginIdentifiers()?.size).toBe(0);
  });

  it('shares a fresh post-save request and keeps its result for the same user', () => {
    const state = TestBed.inject(PluginsStateService);
    state.loadForUser(7).subscribe();
    http.expectOne(base + 'available').flush(active);
    page.ngOnInit();
    http.expectOne(base + 'active').flush(active);
    http.expectOne(base + 'available').flush(active);
    state.loadForUser(7, true).subscribe();
    const stale = http.expectOne(base + 'available');

    page.togglePlugin(1, false);
    page.onSave();
    http.expectOne(base + 'disabled').flush({ status: 'OK' });
    state.loadForUser(7).subscribe();
    http.expectOne(base + 'available').flush({ status: 'OK', data: [] });
    stale.flush(active);
    expect(page.loaded()).toBeTrue();
    state.loadForUser(7).subscribe((value) => expect(value?.size).toBe(0));
    http.expectNone(base + 'available');
    expect(state.availablePluginIdentifiers()?.size).toBe(0);
  });

  it('requires twofactor_config in addition to the plugin permission', () => {
    guard('main', 'twofactor').subscribe((value) => expect(String(value)).toBe('/home/devices'));
    http.expectNone(base + 'available');
    allowed.add('twofactor_config');
    guard('main', 'twofactor').subscribe((value) => expect(value).toBeTrue());
    http
      .expectOne(base + 'available')
      .flush({ status: 'OK', data: [{ id: 2, identifier: 'twofactor' }] });
  });

  it('requires both function and device permissions on main?deviceNumber=...', () => {
    const router = TestBed.inject(Router);
    spyOn(router, 'currentNavigation').and.returnValue({
      extractedUrl: router.parseUrl('/home/plugins/audit/main?deviceNumber=123'),
    } as Navigation);
    guard('main').subscribe((value) => expect(String(value)).toBe('/home/devices'));
    allowed.delete('view');
    allowed.add('device');
    guard('main').subscribe((value) => expect(String(value)).toBe('/home/devices'));
    http.expectNone(base + 'available');
    allowed.add('view');
    guard('main').subscribe((value) => expect(value).toBeTrue());
    http.expectOne(base + 'available').flush(active);
  });

  for (const failure of ['status', 'http', 'refresh']) {
    it('handles save failure at ' + failure, () => {
      page.ngOnInit();
      http.expectOne(base + 'active').flush(active);
      http.expectOne(base + 'available').flush(active);
      page.togglePlugin(1, false);
      page.onSave();
      const save = http.expectOne(base + 'disabled');
      if (failure === 'http') save.flush(null, { status: 500, statusText: 'Failed' });
      else if (failure === 'status') save.flush({ status: 'ERROR' });
      else {
        save.flush({ status: 'OK' });
        http.expectOne(base + 'available').flush({ status: 'ERROR' });
        expect(TestBed.inject(PluginsStateService).availablePluginIdentifiers()).toBeNull();
        page.onSave();
        http.expectNone(base + 'disabled');
      }
      expect(TestBed.inject(SnackBarService).success).not.toHaveBeenCalled();
      expect(page.saving()).toBeFalse();
      expect(page.loaded()).toBe(failure !== 'refresh');
      expect(page.plugins()[0].enabled).toBeFalse();
    });
  }

  it('allows an authenticated token link but preserves an existing forced-reset token', () => {
    const state=TestBed.inject(AuthStateService);
    const route={routeConfig:{path:'reset-password'},queryParamMap:convertToParamMap({token:'email-link'})} as ActivatedRouteSnapshot;
    const result=TestBed.runInInjectionContext(()=>isAnonymousGuard(route,{} as RouterStateSnapshot));
    if(result instanceof Observable) result.subscribe(value=>expect(value).toBeTrue());
    else expect(result).toBeTrue();
    state.pendingPasswordReset.next({token:'forced-link'});
    const forced=TestBed.runInInjectionContext(()=>isAnonymousGuard(route,{} as RouterStateSnapshot));
    expect(String(forced)).toBe('/auth/reset-password?token=forced-link');
  });

  it('redirects pending password reset with token across auth and plugin guards before auth emits', () => {
    const authState = TestBed.inject(AuthStateService);
    // Reset to a fresh ReplaySubject that has not emitted yet to prove no guard hangs.
    authState.isAuthenticated = new (authState.isAuthenticated.constructor as any)(1);
    authState.pendingPasswordReset.next({ token: 'reset-123' });

    const segments = ['plugins', 'audit', 'main'].map((path) => new UrlSegment(path, {}));
    const pluginResult = TestBed.runInInjectionContext(() =>
      isPluginValidGuard(plugin)({}, segments, {} as PartialMatchRouteSnapshot),
    );
    expect(String(pluginResult)).toBe('/auth/reset-password?token=reset-123');

    const routeNoToken = {
      queryParamMap: convertToParamMap({}),
    } as ActivatedRouteSnapshot;
    const routeWithToken = {
      routeConfig: { path: 'reset-password' },
      queryParamMap: convertToParamMap({ token: 'reset-123' }),
    } as ActivatedRouteSnapshot;

    const authResult = TestBed.runInInjectionContext(() =>
      isAuthenticatedGuard(routeNoToken, { url: '/home/devices' } as RouterStateSnapshot),
    );
    expect(String(authResult)).toBe('/auth/reset-password?token=reset-123');

    const anonSignInResult = TestBed.runInInjectionContext(() =>
      isAnonymousGuard(routeNoToken, { url: '/auth/sign-in' } as RouterStateSnapshot),
    );
    expect(String(anonSignInResult)).toBe('/auth/reset-password?token=reset-123');

    const anonResetMissingToken = TestBed.runInInjectionContext(() =>
      isAnonymousGuard(routeNoToken, { url: '/auth/reset-password' } as RouterStateSnapshot),
    );
    expect(String(anonResetMissingToken)).toBe('/auth/reset-password?token=reset-123');

    const misleadingUrl = TestBed.runInInjectionContext(() =>
      isAnonymousGuard(
        {
          queryParamMap: routeWithToken.queryParamMap,
          routeConfig: { path: 'sign-in' },
        } as ActivatedRouteSnapshot,
        { url: '/auth/sign-in?token=reset-password' } as RouterStateSnapshot,
      ),
    );
    expect(String(misleadingUrl)).toBe('/auth/reset-password?token=reset-123');

    const anonResetWithToken = TestBed.runInInjectionContext(() =>
      isAnonymousGuard(routeWithToken, {
        url: '/auth/reset-password?token=reset-123',
      } as RouterStateSnapshot),
    );
    expect(anonResetWithToken).toBeTrue();

    const permResult = TestBed.runInInjectionContext(() =>
      hasPermissionGuard('view')(routeNoToken, {
        url: '/home/settings/plugins',
      } as RouterStateSnapshot),
    );
    expect(String(permResult)).toBe('/auth/reset-password?token=reset-123');
    http.expectNone(base + 'available');
  });

  it('preserves returnUrl on unauthenticated deep links in plugin and permission guards', () => {
    const authState = TestBed.inject(AuthStateService);
    const router = TestBed.inject(Router);
    authState.isAuthenticated.next(false);
    spyOn(router, 'currentNavigation').and.returnValue({
      extractedUrl: router.parseUrl('/home/plugins/audit/main?deviceNumber=42'),
    } as Navigation);

    let pluginResult: boolean | UrlTree | undefined;
    guard('main').subscribe((value) => (pluginResult = value));
    expect(String(pluginResult)).toBe(
      '/auth/sign-in?returnUrl=%2Fhome%2Fplugins%2Faudit%2Fmain%3FdeviceNumber%3D42',
    );

    let permResult: boolean | UrlTree | undefined;
    (
      TestBed.runInInjectionContext(() =>
        hasPermissionGuard('view')(
          {} as ActivatedRouteSnapshot,
          { url: '/home/settings/plugins' } as RouterStateSnapshot,
        ),
      ) as Observable<boolean | UrlTree>
    ).subscribe((value) => (permResult = value));
    expect(String(permResult)).toBe('/auth/sign-in?returnUrl=%2Fhome%2Fsettings%2Fplugins');
    http.expectNone(base + 'available');
  });
});
