import { Info } from '../pages/info/info';
import { ActivatedRoute, Router } from '@angular/router';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { FileDownloadService, TranslateService } from 'hmdm-ui-kit';
import { DetailsFacadeService } from './details-facade.service';

it('discards outdated details on device changes and selection clearing', () => {
  TestBed.configureTestingModule({
    providers: [
      provideHttpClient(), provideHttpClientTesting(), DetailsFacadeService,
      { provide: FileDownloadService, useValue: {} },
      { provide: TranslateService, useValue: {} },
    ],
  });
  const http = TestBed.inject(HttpTestingController);
  const page = TestBed.inject(DetailsFacadeService);
  const url = 'rest/private/plugin-deviceinfo/info/device/';
  page.getDetails('first');
  const first = http.expectOne(url + 'first');
  page.getDetails('second');
  expect(first.cancelled).toBeTrue();
  http.expectOne(url + 'second').flush({ status: 'OK', data: { id: 2 } });
  expect(page.details()).toBeTruthy();
  page.getDetails('third');
  expect(page.details()).toBeNull();
  const third = http.expectOne(url + 'third');
  page.getDetails(null);
  expect(third.cancelled).toBeTrue();
  expect(page.isLoadingDetails()).toBeFalse();
  http.verify();
});

it('removes the selected device from the URL when cleared', () => {
  const navigate = jasmine.createSpy('navigate');
  TestBed.configureTestingModule({ providers: [
    provideHttpClient(), { provide: Router, useValue: { navigate } },
    { provide: ActivatedRoute, useValue: { snapshot: { queryParams: {} } } },
    { provide: DetailsFacadeService, useValue: { getDetails: jasmine.createSpy() } },
  ] });
  const page = TestBed.runInInjectionContext(() => new Info());
  page.ngOnInit();
  page.deviceSearchControl.setValue('device');
  page.deviceSearchControl.reset();
  expect(navigate).toHaveBeenCalledWith([], jasmine.objectContaining({
    queryParams: { deviceNumber: null }, replaceUrl: true,
  }));
});
