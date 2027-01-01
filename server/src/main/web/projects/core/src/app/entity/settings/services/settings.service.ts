import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { THttpResponse } from 'hmdm-ui-kit';
import { forkJoin, map, Observable } from 'rxjs';
import { TDevicesSettingsDTO } from '../types/devices-settings-dto.type';
import { TSettingsDTO } from '../types/settings-dto.type';
import { HttpContext } from '@angular/common/http';
import { AUTH_HANDLES_APPLICATION_ERROR } from '../../../shared/interceptors/response-alert.interceptor';

export class InvalidPasswordResetTokenError extends Error {}

@Injectable({
  providedIn: 'root',
})
export class SettingsService {
  private http: HttpClient = inject(HttpClient);

  getSettings(): Observable<TSettingsDTO> {
    return this.http
      .get<THttpResponse<TSettingsDTO>>('rest/private/settings')
      .pipe(map((response) => response.data));
  }

  getPublicPasswordResetSettings(token: string): Observable<TSettingsDTO> {
    return this.http
      .get<THttpResponse<TSettingsDTO>>(`rest/public/passwordReset/settings/${encodeURIComponent(token)}`, {
        context: new HttpContext().set(AUTH_HANDLES_APPLICATION_ERROR, true),
      })
      .pipe(map((response) => {
        if (response.status === 'ERROR' && response.message === 'error.user.not.found') {
          throw new InvalidPasswordResetTokenError();
        }
        if (response.status !== 'OK' || !response.data) throw new Error('Password reset settings are unavailable');
        return response.data;
      }));
  }

  updateSettings(settings: TSettingsDTO): Observable<boolean> {
    return forkJoin([
      this.http.post<THttpResponse<void>>('rest/private/settings/misc', settings),
      this.http.post<THttpResponse<void>>('rest/private/settings/lang', settings),
      this.http.post<THttpResponse<void>>('rest/private/settings/twoFactor', settings),
    ]).pipe(map((responses) => responses.every((r) => r?.status === 'OK')));
  }

  getDevicesSettingsByRole(roleId: number): Observable<TDevicesSettingsDTO> {
    return this.http
      .get<THttpResponse<TDevicesSettingsDTO>>(`rest/private/settings/userRole/${roleId}`)
      .pipe(map((response) => response.data));
  }

  updateDevicesSettings(settings: TDevicesSettingsDTO): Observable<boolean> {
    return this.http
      .post<THttpResponse<void>>('rest/private/settings/userRoles/common', [settings])
      .pipe(map((res) => res?.status === 'OK'));
  }
}
