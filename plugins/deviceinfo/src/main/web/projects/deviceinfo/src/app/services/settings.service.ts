import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { THttpResponse } from 'hmdm-ui-kit';
import { map, Observable } from 'rxjs';
import { TSettingsDTO } from '../types/settings-dto.type';

@Injectable({
  providedIn: 'root',
})
export class SettingsService {
  private readonly http: HttpClient = inject(HttpClient);

  saveSettings(body: TSettingsDTO): Observable<boolean> {
    return this.http
      .put<THttpResponse<void>>('rest/private/plugin-deviceinfo/settings', body)
      .pipe(map((res) => res?.status === 'OK'));
  }

  fetchSettings(): Observable<TSettingsDTO> {
    return this.http
      .get<
        THttpResponse<TSettingsDTO>
      >('rest/private/plugin-deviceinfo/settings')
      .pipe(map((response) => {
        if (response.status !== 'OK' || !response.data) throw new Error(response.message || 'Failed to load settings');
        return response.data;
      }));
  }
}
