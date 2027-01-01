import {inject, Injectable, linkedSignal, signal, WritableSignal} from '@angular/core';
import {HttpClient, HttpHeaders} from '@angular/common/http';
import {TLicensesRestAPI, TLicensesRestDTO} from '../types/licenses-rest-dto.type';
import {finalize, take} from 'rxjs';
import {LicenseService} from '../../auth/services/license.service';
import {UserStateService} from '../../shared/services/user-state.service';
import {SnackBarService, THttpResponse} from 'hmdm-ui-kit';

@Injectable({providedIn: 'root'})
export class LicensesRestService {
  private readonly http = inject(HttpClient);
  private readonly licenseService = inject(LicenseService);
  private readonly snackBarService = inject(SnackBarService);
  private readonly session = inject(UserStateService).session;
  private readonly licensesRestUrl = 'rest/private/plugin/license';

  private readonly _licensesData = linkedSignal({
    source: this.session,
    computation: (): TLicensesRestDTO[] => [],
  });
  licensesData = this._licensesData.asReadonly();
  private _licensesLoading: WritableSignal<boolean> = signal<boolean>(false);
  licensesLoading = this._licensesLoading.asReadonly();

  getLicensesData() {
    const session = this.session();
    if (!session) return;
    this._licensesLoading.set(true);

    this.http.get<TLicensesRestAPI>(`${this.licensesRestUrl}/search`)
    .pipe(
      take(1),
      finalize(() => this._licensesLoading.set(false)),
    )
    .subscribe({
      next: (value) => {
        if (session === this.session() && value?.status === 'OK') {
          this._licensesData.set(value.data ?? []);
        }
      },
      error: () => {},
    });
  }

  deleteLicense(licenseId: number) {
    this._licensesLoading.set(true);
    this.http.delete<THttpResponse<any>>(`${this.licensesRestUrl}/${licenseId}`)
    .pipe(
      take(1),
      finalize(() => this._licensesLoading.set(false)),
    )
    .subscribe({
      next: (value) => {
        if (value?.status === 'OK') {
          this.snackBarService.success('success.operation.completed');
          this.getLicensesData();
          this.licenseService.refreshLicenses();
        }
      },
      error: () => {},
    });
  }

  addLicense(key: string) {
    const headers = new HttpHeaders({ 'Content-Type': 'text/plain' });
    this._licensesLoading.set(true);
    this.http.put<TLicensesRestAPI>(this.licensesRestUrl, key, {headers})
    .pipe(
      take(1),
      finalize(() => this._licensesLoading.set(false)),
    )
    .subscribe({
      next: (value) => {
        if (value?.status === 'OK') {
          this.snackBarService.success('success.operation.completed');
          this.getLicensesData();
          this.licenseService.refreshLicenses();
        }
      },
      error: () => {},
    });
  }
}
