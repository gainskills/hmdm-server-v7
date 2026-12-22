import {inject, Injectable} from '@angular/core';
import {HttpClient} from '@angular/common/http';
import {Observable} from 'rxjs';
import {THttpResponse} from 'hmdm-ui-kit';
import {TAppUpdate, TUpdateForm} from '../types/updates.types';

type UpdateCheck = TAppUpdate[] | { updates: TAppUpdate[]; sendStatsEnabled: boolean };

@Injectable({
  providedIn: 'root',
})
export class UpdatesService {
  private readonly http = inject(HttpClient);

  checkUpdates(): Observable<THttpResponse<UpdateCheck>> {
    return this.http.get<THttpResponse<UpdateCheck>>('rest/private/update/check?includeDefaults=true');
  }

  getUpdates(form: TUpdateForm): Observable<THttpResponse<TAppUpdate[]>> {
    return this.http.post<THttpResponse<TAppUpdate[]>>('rest/private/update', form);
  }
}
