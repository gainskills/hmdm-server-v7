import { FileDownloadService } from 'hmdm-ui-kit';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { fakeAsync, TestBed, tick } from '@angular/core/testing';
import { ActivatedRoute } from '@angular/router';
import { Main } from '../pages/main/main';

it('restores filters once and keeps background refreshes behind user searches', fakeAsync(() => {
  TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(),
    { provide: FileDownloadService, useValue: {} },
    { provide: ActivatedRoute, useValue: { snapshot: { queryParams: { deviceNumber: 'field' } } } }] });
  const hidden = spyOnProperty(document, 'hidden').and.returnValue(false);
  const http = TestBed.inject(HttpTestingController);
  const url = 'rest/private/plugin-devicelog/search';
  const page = TestBed.runInInjectionContext(() => new Main());
  page.ngOnInit();
  page.tableSearchControl.setValue('saved');
  tick(300);
  const first = http.expectOne(url);
  expect(first.request.body.deviceFilter).toBe('field');
  expect(first.request.body.messageFilter).toBe('saved');
  const empty = { status: 'OK', data: { items: [], totalItemsCount: 0 } };
  tick(60000);
  http.expectNone(url);
  first.flush(empty);
  tick(60000);
  const refresh = http.expectOne(url);
  page.tableSearchControl.setValue('new');
  tick(300);
  expect(refresh.cancelled).toBeTrue();
  http.expectOne(url).flush(empty);
  hidden.and.returnValue(true);
  document.dispatchEvent(new Event('visibilitychange'));
  tick(120000);
  http.expectNone(url);
  page.ngOnDestroy();
  http.verify();
}));
