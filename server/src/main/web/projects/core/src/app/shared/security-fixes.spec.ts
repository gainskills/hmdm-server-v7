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
import { SnackBarService } from './services/snack-bar.service';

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
});
