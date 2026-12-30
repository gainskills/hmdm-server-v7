import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { fakeAsync, TestBed, tick } from '@angular/core/testing';
import { TranslateService } from '@ngx-translate/core';
import { DashboardFacadeService } from './dashboard-facade.service';

it('refreshes application counts and charts when the dashboard tab becomes visible', fakeAsync(() => {
  TestBed.configureTestingModule({
    providers: [
      provideHttpClient(),
      provideHttpClientTesting(),
      DashboardFacadeService,
      { provide: TranslateService, useValue: { instant: (key: string) => key } },
    ],
  });
  const http = TestBed.inject(HttpTestingController);
  const hidden = spyOnProperty(document, 'hidden').and.returnValue(false);
  const dashboard = TestBed.inject(DashboardFacadeService);
  const url = 'rest/private/summary/devices';
  const respond = (count: number, statusRefreshPending = false) =>
    http.expectOne(url).flush({
      status: 'OK',
      data: {
        statusRefreshPending,
        installSummary: [{ stringAttr: 'VERSION_MISMATCH', number: count }],
        appMismatchByConfig: [count],
      },
    });
  respond(0, true);
  hidden.and.returnValue(true);
  document.dispatchEvent(new Event('visibilitychange'));
  tick(1000);
  http.expectNone(url);
  hidden.and.returnValue(false);
  document.dispatchEvent(new Event('visibilitychange'));
  respond(0, true);
  tick(1000);
  respond(1);
  tick(3000);
  expect(dashboard.getSummaryCount(dashboard.summary()?.installSummary, 'VERSION_MISMATCH')).toBe(1);
  expect(dashboard.applicationCircleData().datasets[0].data).toEqual([0, 1, 0]);
  expect(dashboard.applicationChartData().datasets[1].data).toEqual([1]);
  http.verify();
}));
