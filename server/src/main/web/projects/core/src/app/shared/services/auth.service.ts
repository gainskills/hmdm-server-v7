import { HttpClient, HttpContext } from '@angular/common/http';
import { inject, Injectable, signal, WritableSignal } from '@angular/core';
import {
  catchError,
  defer,
  defaultIfEmpty,
  EMPTY,
  filter,
  finalize,
  from,
  map,
  Observable,
  of,
  switchMap,
  take,
  tap,
  throwError,
} from 'rxjs';
import { TUserDTO } from '../../entity/user/types/user-dto.type';
import { TAuthConfig } from '../types/auth-config.type';
import { TSignInRequest } from '../types/sign-in-request.type';
import { AuthStateService } from './auth-state.service';
import { Router } from '@angular/router';
import {
  ConfigurationsOptionsService,
  GroupsOptionsService,
  SKIP_ALERT,
  SnackBarService,
  THttpResponse,
} from 'hmdm-ui-kit';
import { PluginsStateService } from './plugins-state.service';
import { UserStateService } from './user-state.service';
import { TAuthFlow } from '../../auth/types/auth-flow.type';
import { LicenseService } from '../../auth/services/license.service';
import { AUTH_HANDLES_APPLICATION_ERROR } from '../interceptors/response-alert.interceptor';

@Injectable({
  providedIn: 'root',
})
export class AuthService {
  private readonly http: HttpClient = inject(HttpClient);
  private readonly authStateService: AuthStateService = inject(AuthStateService);
  private readonly router: Router = inject(Router);
  private readonly snackbarService = inject(SnackBarService);
  private readonly plugins = inject(PluginsStateService);
  private readonly userStateService = inject(UserStateService);
  private readonly licenseService = inject(LicenseService);
  private readonly configurationsOptionsService = inject(ConfigurationsOptionsService, { optional: true });
  private readonly groupsOptionsService = inject(GroupsOptionsService, { optional: true });

  private _authOptions: WritableSignal<TAuthConfig | null> = signal(null);
  private _currentUser: WritableSignal<TUserDTO | null> = signal(null);
  private identityGeneration = 0;
  private loadedIdentityGeneration = -1;

  authOptions = this._authOptions.asReadonly();
  currentUser = this._currentUser.asReadonly();

  pendingUserId = signal<number | null>(null);
  private isTwoFactorPending = signal<boolean>(false);
  readonly twoFactorPending = this.isTwoFactorPending.asReadonly();

  constructor() {
    this.authStateService.isAuthenticated.subscribe((authenticated) => {
      if (!authenticated) {
        this.beginIdentityTransition();
        this.pendingUserId.set(null);
        this.isTwoFactorPending.set(false);
        this._currentUser.set(null);
        this.userStateService.setCurrentUser(null);
        this.configurationsOptionsService?.clear();
        this.groupsOptionsService?.clear();
      }
    });
  }

  init(): Observable<void> {
    return defer(() => {
      const generation = this.identityGeneration;
      this.authStateService.isAuthenticated.next(true);
      return this.loadAuthOptions().pipe(
        // Options refresh is secondary once identity is established; keep the loaded config.
        catchError(() => of(void 0)),
        filter(() => generation === this.identityGeneration),
      );
    });
  }

  loadAuthOptions(): Observable<void> {
    return this.getOptions().pipe(
      map((options) => {
        this._authOptions.set(options);
      }),
    );
  }

  getCurrentUser(): Observable<TUserDTO> {
    return defer(() => {
      const generation = ++this.identityGeneration;
      return this.http.get<THttpResponse<TUserDTO>>('rest/private/users/current').pipe(
        filter(() => generation === this.identityGeneration),
        map((response) => response.data),
        tap((user) => {
          const previous = this._currentUser();
          const userChanged = !previous || previous.id !== user?.id || previous.customerId !== user?.customerId;
          this._currentUser.set(user);
          this.userStateService.setCurrentUser(user);
          this.loadedIdentityGeneration = generation;
          if (userChanged) {
            this.licenseService.reset();
            if (user) {
              this.configurationsOptionsService?.reloadIfLoaded();
              this.groupsOptionsService?.reloadIfLoaded();
            } else {
              this.configurationsOptionsService?.clear();
              this.groupsOptionsService?.clear();
            }
          }
        }),
      );
    });
  }

  beginIdentityTransition(): () => boolean {
    const generation = ++this.identityGeneration;
    return () => generation === this.identityGeneration;
  }

  /** Read-only ownership check for host-integrated plugins; never advances authentication state. */
  captureIdentity(): () => boolean {
    const generation = this.identityGeneration;
    return () => generation === this.identityGeneration && generation === this.loadedIdentityGeneration
      && this._currentUser() !== null;
  }

  signIn(credentials: TSignInRequest): Observable<TAuthFlow> {
    return defer(() => {
      const generation = ++this.identityGeneration;
      return this.preparePassword(credentials.password).pipe(
        filter(() => generation === this.identityGeneration),
        switchMap((hashedPassword) => {
          const preparedCredentials = { ...credentials, password: hashedPassword };
          return this.http.post<THttpResponse<TUserDTO | null>>(
            'rest/public/auth/login',
            preparedCredentials,
            { context: new HttpContext().set(AUTH_HANDLES_APPLICATION_ERROR, true) },
          );
        }),
        filter(() => generation === this.identityGeneration),
        tap((response) => {
          if (response.status === 'ERROR') this.snackbarService.error('login.password.incorrect');
        }),
        filter((response) => response.status === 'OK'),
        switchMap((response) => {
          const user = response.data;
          if (user?.passwordReset && user?.passwordResetToken) {
            this.authStateService.pendingPasswordReset.next({ token: user.passwordResetToken });
            this.router.navigate(['/auth/reset-password'], { queryParams: { token: user.passwordResetToken } });
            return EMPTY;
          }
          if (user?.twoFactor) {
            return this.http.get<THttpResponse<{ valid: boolean }>>('rest/private/plugin-twofactor/license').pipe(
              filter(() => generation === this.identityGeneration),
              map((licenseResp) => {
                if (licenseResp?.data?.valid) {
                  this.pendingUserId.set(user.id);
                  this.isTwoFactorPending.set(true);
                  return user.twoFactorAccepted
                    ? { flow: 'VERIFY' as const, customerId: user.customerId }
                    : { flow: 'SETUP' as const, customerId: user.customerId };
                }
                return { flow: 'DIRECT' as const };
              }),
              catchError(() => generation === this.identityGeneration ? of({ flow: 'DIRECT' as const }) : EMPTY),
            );
          }
          return of({ flow: 'DIRECT' as const });
        }),
        switchMap((res) => {
          if (res.flow === 'DIRECT') {
            this.isTwoFactorPending.set(false);
            return this.getCurrentUser().pipe(
              switchMap(() => this.init()),
              map(() => res),
            );
          }
          return of(res);
        }),
        take(1),
      );
    });
  }

  verifyTwoFactorCode(code: string) {
    return defer(() => {
      const generation = this.identityGeneration;
      const userId = this.pendingUserId();
      if (!userId || !this.isTwoFactorPending()) return EMPTY;

      return this.http.get<THttpResponse<any>>(
        `rest/private/plugin-twofactor/verify/${userId}/${encodeURIComponent(code)}`,
      ).pipe(
        take(1),
        filter(() => generation === this.identityGeneration),
        switchMap((response) => {
          if (response.status === 'OK') {
            return this.getCurrentUser().pipe(
              switchMap(() => this.init()),
              tap(() => {
                this.isTwoFactorPending.set(false);
                this.pendingUserId.set(null);
              }),
              map(() => response),
            );
          }
          return of(response);
        }),
      );
    });
  }

  getIs2FAPending(): boolean {
    return this.isTwoFactorPending();
  }

  recoverPassword(login: string): Observable<void> {
    return this.http
      .get<THttpResponse<void>>(`rest/public/passwordReset/recover/${encodeURIComponent(login)}`, {
        context: new HttpContext().set(AUTH_HANDLES_APPLICATION_ERROR, true),
      })
      .pipe(
        take(1),
        tap((response) => {
          if (response.status === 'ERROR') {
            this.snackbarService.error(response.message ?? 'error.internal.server');
          }
        }),
        filter((response) => response.status === 'OK'),
        map(() => void 0),
      );
  }

  resetPassword(token: string, newPassword: string): Observable<void> {
    return defer(() => {
      const initiatingUserId = this.currentUser()?.id;
      const forcedReset = this.authStateService.pendingPasswordReset.value?.token === token;
      return this.hashPasswordMd5(newPassword).pipe(
        switchMap((hashedPassword) =>
          this.http.post<THttpResponse<TUserDTO>>(
            'rest/public/passwordReset/reset',
            { passwordResetToken: token, newPassword: hashedPassword },
            { context: new HttpContext().set(AUTH_HANDLES_APPLICATION_ERROR, true) },
          ),
        ),
        take(1),
        tap((response) => {
          if (response.status === 'ERROR') this.snackbarService.error('login.password.reset.error');
        }),
        filter((response) => response.status === 'OK'),
        switchMap((response) => {
          this.authStateService.pendingPasswordReset.next(null);
          this.snackbarService.success('success.operation.completed');
          // A failed boot lookup can leave a valid cookie with no known identity.
          if (initiatingUserId != null ? initiatingUserId !== response.data?.id : !forcedReset) {
            return this.logout().pipe(defaultIfEmpty(void 0));
          }
          this.authStateService.isAuthenticated.next(false);
          this.router.navigate(['/auth/sign-in']);
          return of(void 0);
        }),
        map(() => void 0),
      );
    });
  }

  logout(): Observable<void> {
    this.authStateService.isAuthenticated.next(false);
    this.plugins.reset();
    this.licenseService.reset();
    this.pendingUserId.set(null);
    this.isTwoFactorPending.set(false);
    return this.http.post<void>('rest/public/auth/logout', {}, { context: new HttpContext().set(SKIP_ALERT, true) }).pipe(
      take(1),
      catchError((error) => {
        if (error.status !== 403) this.snackbarService.warning('error.logout.unconfirmed');
        return EMPTY;
      }),
      finalize(() => {
        this.router.navigate(['/auth/sign-in']);
      }),
    );
  }

  /** Uppercase MD5 digest expected by non-login password mutation endpoints (reset, profile, user management, signup). */
  hashPasswordMd5(password: string): Observable<string> {
    return from(import('md5')).pipe(
      map((module) => module.default || module),
      map((md5) => md5(password).toUpperCase()),
    );
  }

  /** Login password encoding: RSA-encrypted when transmit.password=true, uppercase MD5 otherwise. */
  preparePassword(password: string): Observable<string> {
    const authConfig = this._authOptions();

    if (!authConfig) return throwError(() => new Error('Auth options are not loaded'));
    if (!authConfig.publicKey) {
      return this.hashPasswordMd5(password);
    } else {
      // Encrypt with public key when available (consumed by POST /rest/public/auth/login)
      return from(import('jsencrypt')).pipe(
        map((module) => module.default),
        map((JSEncrypt) => {
          const encrypt = new JSEncrypt();
          encrypt.setPublicKey(authConfig.publicKey!);
          return encrypt.encrypt(password) || '';
        }),
      );
    }
  }

  hasPermission(permission: string): boolean {
    const user = this._currentUser();

    if (!user) {
      return false;
    }

    if (user.superAdmin || user.userRole.permissions.find((p) => p.name === permission)) {
      return true;
    }

    return false;
  }

  private getOptions(): Observable<TAuthConfig> {
    return this.http
      .get<THttpResponse<TAuthConfig>>('rest/public/auth/options')
      .pipe(map((response) => {
        if (response.status !== 'OK' || !response.data) throw new Error('Auth options are unavailable');
        return response.data;
      }));
  }
}
