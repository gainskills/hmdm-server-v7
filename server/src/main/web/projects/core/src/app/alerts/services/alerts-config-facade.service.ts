import {computed, DestroyRef, inject, Injectable, linkedSignal, signal} from '@angular/core';
import {takeUntilDestroyed} from '@angular/core/rxjs-interop';
import {FileDownloadService} from 'hmdm-ui-kit';
import {UserStateService} from '../../shared/services/user-state.service';
import {AlertService} from '../../entity/alert/services/alert.service';
import {TAlertResponse} from '../../entity/alert/types/alert-dto.type';
import {finalize, Subscription, take} from 'rxjs';
import {TAlertBodyDTO} from '../../entity/alert/types/alert-body-dto.type';

@Injectable()
export class AlertsConfigFacadeService {
  private readonly alertService = inject(AlertService);
  private readonly fileDownloadService = inject(FileDownloadService);
  private readonly session = inject(UserStateService).session;
  private readonly destroyRef = inject(DestroyRef);
  private readonly result = linkedSignal({source: this.session, computation: (): TAlertResponse | null => null});
  private request?: Subscription;
  readonly isAlertsLoading = signal(false);
  readonly isExporting = signal(false);
  readonly alerts = computed(() => this.result()?.items ?? []);
  readonly totalAlerts = computed(() => this.result()?.totalItemsCount ?? 0);

  getAlerts(body: TAlertBodyDTO) {
    this.request?.unsubscribe();
    const session = this.session();
    if (!session) return;
    this.isAlertsLoading.set(true);
    this.request = this.alertService.getAlertsHttp(body)
      .pipe(
        take(1),
        takeUntilDestroyed(this.destroyRef),
        finalize(() => this.isAlertsLoading.set(false)),
      )
      .subscribe({
        next: (res) => {
          if (session === this.session()) this.result.set(res);
        },
        error: () => {},
      });
  }

  exportAlerts(body: TAlertBodyDTO) {
    if (this.isExporting()) return;
    const session = this.session();
    if (!session) return;
    this.isExporting.set(true);
    this.alertService.exportAlerts(body)
      .pipe(
        take(1),
        takeUntilDestroyed(this.destroyRef),
        finalize(() => this.isExporting.set(false)),
      )
      .subscribe({
        next: (content) => {
          if (session === this.session()) {
            this.fileDownloadService.downloadArrayBuffer('alerts.csv', content, 'text/csv;charset=utf-8');
          }
        },
        error: () => {},
      });
  }
}
