import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { provideRouter } from '@angular/router';
import { PLUGIN_IDENTITY, SnackBarService } from 'hmdm-ui-kit';
import { appConfig } from '../app.config';
import { AuthService } from './services/auth.service';
import { UserStateService } from './services/user-state.service';
import { TUserDTO } from '../entity/user/types/user-dto.type';

describe('Read-only plugin host identity', () => {
  it('projects existing state and invalidates ownership synchronously at transition start', () => {
    const provider = appConfig.providers.find((p: any) => p?.provide === PLUGIN_IDENTITY);
    expect(provider).withContext('Core must provide the shared identity token').toBeDefined();
    if (!provider) return;
    TestBed.configureTestingModule({ providers: [provider, provideRouter([]), provideHttpClient(),
      provideHttpClientTesting(), { provide: SnackBarService, useValue: {} }] });
    const auth = TestBed.inject(AuthService);
    const users = TestBed.inject(UserStateService);
    const bridge = TestBed.inject(PLUGIN_IDENTITY);
    const http = TestBed.inject(HttpTestingController);
    const user = { id: 42, customerId: 10, allDevicesAvailable: true,
      userRole: { permissions: [{ name: 'plugin_push_delete' }] }, authToken: 'never-export' } as TUserDTO;
    const authenticate = (value: TUserDTO) => {
      auth.getCurrentUser().subscribe();
      http.expectOne('rest/private/users/current').flush({ status: 'OK', data: value });
    };
    authenticate(user);
    expect(bridge.current()).toEqual({ userId: 42, customerId: 10, unrestrictedDevices: true });
    expect(bridge.hasPermission('plugin_push_delete')).toBeTrue();
    expect(bridge.hasPermission('plugin_audit_delete')).toBeFalse();
    const owned = bridge.captureIdentity();
    expect(owned()).toBeTrue();
    auth.beginIdentityTransition();
    expect(owned()).toBeFalse();
    expect(bridge.captureIdentity()()).withContext('Do not admit destructive work under the old identity during transition').toBeFalse();
    authenticate(user);
    const next = bridge.captureIdentity();
    expect(next()).toBeTrue();
    users.setCurrentUser({ ...user, customerId: 20 });
    expect(next()).toBeFalse();
    authenticate({ ...user, customerId: 20 });
    const logout = bridge.captureIdentity();
    expect(logout()).toBeTrue();
    auth.logout().subscribe();
    expect(logout()).toBeFalse();
    expect(bridge.current()).toBeNull();
    http.expectOne('rest/public/auth/logout').flush(null);
    for (const userRole of [undefined, {}]) {
      authenticate({ id: 42, customerId: 10, userRole } as TUserDTO);
      expect(bridge.current()?.unrestrictedDevices).toBeFalse();
      expect(bridge.hasPermission('plugin_push_delete')).toBeFalse();
    }
    authenticate({ id: 42, customerId: 10, superAdmin: true } as TUserDTO);
    expect(bridge.current()?.unrestrictedDevices).toBeTrue();
    expect(bridge.hasPermission('plugin_push_delete')).toBeTrue();
    http.verify();
  });
});
