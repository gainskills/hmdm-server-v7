import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { THttpResponse } from 'hmdm-ui-kit';
import { Observable } from 'rxjs';

export type PushRetentionSettings = { autoCleanup: boolean; retentionDays: number | null };
export type PushCleanupResult = { deletedCount: number; limitReached: boolean; partialProgress?: boolean };

@Injectable({
  providedIn: 'root',
})
export class SettingsService {
  private readonly http: HttpClient = inject(HttpClient);

  fetchSettings(): Observable<THttpResponse<PushRetentionSettings>> {
    return this.http.get<THttpResponse<PushRetentionSettings>>('rest/private/plugin-push/settings');
  }

  saveSettings(settings: PushRetentionSettings): Observable<THttpResponse<void>> {
    return this.http.put<THttpResponse<void>>('rest/private/plugin-push/settings', settings);
  }

  purgeMessages(days: number): Observable<THttpResponse<PushCleanupResult>> {
    return this.http.post<THttpResponse<PushCleanupResult>>(`rest/private/plugin-push/purge/${days}`, {});
  }
}
