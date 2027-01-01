import { computed, DOCUMENT, inject, Injectable, signal, WritableSignal } from '@angular/core';
import { TranslateService } from '@ngx-translate/core';
import { ChartConfiguration } from 'chart.js';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { catchError, EMPTY, expand, fromEvent, startWith, switchMap, timer } from 'rxjs';
import { SummaryService } from '../../entity/summary/services/summary.service';
import { TSummaryResponse } from '../../entity/summary/types/summary-response.type';

@Injectable()
export class DashboardFacadeService {
  private summaryService = inject(SummaryService);
  private translateService = inject(TranslateService);

  private _enrollmentCircleData: WritableSignal<ChartConfiguration['data']> = signal({
    datasets: [],
  });
  private _enrollmentChartData: WritableSignal<ChartConfiguration['data']> = signal({
    datasets: [],
  });
  private _deviceCircleData: WritableSignal<ChartConfiguration['data']> = signal({ datasets: [] });
  private _deviceChartData: WritableSignal<ChartConfiguration['data']> = signal({ datasets: [] });
  private _applicationCircleData: WritableSignal<ChartConfiguration['data']> = signal({
    datasets: [],
  });
  private _applicationChartData: WritableSignal<ChartConfiguration['data']> = signal({
    datasets: [],
  });
  private _summary: WritableSignal<TSummaryResponse | null> = signal<TSummaryResponse | null>(null);

  enrollmentCircleData = this._enrollmentCircleData.asReadonly();
  enrollmentChartData = this._enrollmentChartData.asReadonly();
  deviceCircleData = this._deviceCircleData.asReadonly();
  deviceChartData = this._deviceChartData.asReadonly();
  applicationCircleData = this._applicationCircleData.asReadonly();
  applicationChartData = this._applicationChartData.asReadonly();
  summary = this._summary.asReadonly();

  readonly activeDevicesCount = computed(() =>
    this.getSummaryCount(this._summary()?.statusSummary, 'green'),
  );
  readonly offlineDevicesCount = computed(() =>
    this.getSummaryCount(this._summary()?.statusSummary, 'red'),
  );
  readonly idleDevicesCount = computed(() =>
    this.getSummaryCount(this._summary()?.statusSummary, 'yellow'),
  );
  readonly installFailedCount = computed(() =>
    this.getSummaryCount(this._summary()?.installSummary, 'FAILURE'),
  );
  readonly installMismatchCount = computed(() =>
    this.getSummaryCount(this._summary()?.installSummary, 'VERSION_MISMATCH'),
  );
  readonly installCompletedCount = computed(() =>
    this.getSummaryCount(this._summary()?.installSummary, 'SUCCESS'),
  );

  getSummaryCount(items: { stringAttr: string; number: number }[] | undefined, key: string): number {
    return items?.find((item) => item.stringAttr === key)?.number ?? 0;
  }

  constructor() {
    const document = inject(DOCUMENT);
    fromEvent(document, 'visibilitychange')
      .pipe(
        startWith(null),
        switchMap(() => {
          if (document.hidden) return EMPTY;
          return this.summaryService.getSummary().pipe(
            expand((summary, index) =>
              summary?.statusRefreshPending
                ? timer(1000 * 2 ** Math.min(index, 5)).pipe(
                    switchMap(() => this.summaryService.getSummary()),
                  )
                : EMPTY,
            ),
            catchError(() => EMPTY),
          );
        }),
        takeUntilDestroyed(),
      )
      .subscribe((summary) => {
        if (!summary) {
          return;
        }
        this.initEnrollmentCircleData(summary);
        this.initEnrollmentChartData(summary);
        this.initDeviceCircleData(summary);
        this.initDeviceChartData(summary);
        this.initApplicationCircleData(summary);
        this.initApplicationChartData(summary);
        this._summary.set(summary);
      });
  }

  private initEnrollmentCircleData(summary: TSummaryResponse): void {
    const enrolledEarlier = Math.max(0, summary.devicesEnrolled - summary.devicesEnrolledLastMonth);
    this._enrollmentCircleData.set({
      labels: [
        this.translateService.instant('summary.devices.enrolled.earlier'),
        this.translateService.instant('summary.devices.enrolled.monthly'),
      ],
      datasets: [
        {
          data: [enrolledEarlier, summary.devicesEnrolledLastMonth],
          backgroundColor: ['#9ec4cc', '#2b6777'],
        },
      ],
    });
  }

  private initEnrollmentChartData(summary: TSummaryResponse): void {
    this._enrollmentChartData.set({
      labels: summary.devicesEnrolledMonthly?.map((item) => item.stringAttr),
      datasets: [
        {
          data: summary.devicesEnrolledMonthly?.map((item) => item.number),
          backgroundColor: '#2b6777',
          borderColor: '#2b6777',
        },
      ],
    });
  }

  private initDeviceCircleData(summary: TSummaryResponse): void {
    this._deviceCircleData.set({
      labels: [
        this.translateService.instant('summary.devices.active'),
        this.translateService.instant('summary.devices.offline'),
        this.translateService.instant('summary.devices.idle'),
      ],
      datasets: [
        {
          data: [
            this.getSummaryCount(summary.statusSummary, 'green'),
            this.getSummaryCount(summary.statusSummary, 'red'),
            this.getSummaryCount(summary.statusSummary, 'yellow'),
          ],
          backgroundColor: ['#2b6777', '#c93b3b', '#d98a1f'],
        },
      ],
    });
  }

  private initDeviceChartData(summary: TSummaryResponse): void {
    const datasets = [
      {
        label: this.translateService.instant('summary.devices.active'),
        data: summary.statusOnlineByConfig,
        backgroundColor: '#2b6777',
      },
      {
        label: this.translateService.instant('summary.devices.offline'),
        data: summary.statusOfflineByConfig,
        backgroundColor: '#c93b3b',
      },
      {
        label: this.translateService.instant('summary.devices.idle'),
        data: summary.statusIdleByConfig,
        backgroundColor: '#d98a1f',
      },
    ];

    this._deviceChartData.set({
      labels: summary.topConfigs,
      datasets: datasets,
    });
  }

  private initApplicationCircleData(summary: TSummaryResponse): void {
    this._applicationCircleData.set({
      labels: [
        this.translateService.instant('summary.devices.installation.failed'),
        this.translateService.instant('summary.devices.version.mismatch'),
        this.translateService.instant('summary.devices.installation.completed'),
      ],
      datasets: [
        {
          data: [
            this.getSummaryCount(summary.installSummary, 'FAILURE'),
            this.getSummaryCount(summary.installSummary, 'VERSION_MISMATCH'),
            this.getSummaryCount(summary.installSummary, 'SUCCESS'),
          ],
          backgroundColor: ['#c93b3b', '#d98a1f', '#2b6777'],
        },
      ],
    });
  }

  private initApplicationChartData(summary: TSummaryResponse): void {
    const datasets = [
      {
        label: this.translateService.instant('summary.devices.installation.failed'),
        data: summary.appFailureByConfig,
        backgroundColor: '#c93b3b',
      },
      {
        label: this.translateService.instant('summary.devices.version.mismatch'),
        data: summary.appMismatchByConfig,
        backgroundColor: '#d98a1f',
      },
      {
        label: this.translateService.instant('summary.devices.installation.completed'),
        data: summary.appSuccessByConfig,
        backgroundColor: '#2b6777',
      },
    ];

    this._applicationChartData.set({
      labels: summary.topConfigs,
      datasets: datasets,
    });
  }
}
