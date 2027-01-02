import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { ApplicationDialogService } from '../../applications/services/application-dialog.service';
import { ConfigurationService } from '../../shared/services/configuration.service';
import { EnrollmentWizardService } from './enrollment-wizard.service';

it('checks every bounded wizard page and assigns only devices without reports', () => {
  TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(),
    { provide: ApplicationDialogService, useValue: {} }, { provide: ConfigurationService, useValue: {} }] });
  const wizard = TestBed.inject(EnrollmentWizardService);
  const http = TestBed.inject(HttpTestingController);
  const pages = () => {
    const url = 'rest/private/devices/search';
    const first = http.expectOne(url);
    const size = first.request.body.pageSize;
    expect(size).toBeLessThanOrEqual(1000);
    if (size > 1000) throw new Error('Unbounded enrollment request');
    const items = Array.from({ length: size }, (_, i) => ({ id: i + 2, lastUpdate: i < 2 ? 0 : 10 }));
    first.flush({ status: 'OK', data: { configurations: {}, devices: { items, totalItemsCount: size + 1 } } });
    const second = http.expectOne(url);
    expect(second.request.body).toEqual({ ...first.request.body, pageNum: 2 });
    second.flush({ status: 'OK', data: { configurations: {}, devices: { items: [{ id: 1 }], totalItemsCount: size + 1 } } });
    return size;
  };
  let count = 0;
  wizard.countEnrolledDevices(3).subscribe(value => count = value);
  const total = http.expectOne('rest/private/devices/search');
  expect(total.request.body).toEqual(jasmine.objectContaining({ configurationId: 3, pageSize: 1, dateFrom: new Date(1).toISOString() }));
  total.flush({ status: 'OK', data: { configurations: {}, devices: { items: [{ id: 1 }], totalItemsCount: 1200 } } });
  expect(count).toBe(1200);
  let recent = 0;
  wizard.getRecentlyEnrolledDevices(3).subscribe(rows => recent = rows.length);
  const size = pages();
  expect(recent).toBe(size + 1);
  wizard.assignToDevices(3).subscribe(first => expect(first?.id).toBe(3));
  pages();
  const save = http.expectOne('rest/private/devices?onlyUnreported=true');
  expect(save.request.body).toEqual({ ids: [1, 2, 3], configurationId: 3 });
  // The server's winner differs from both the first discovered and first requested ID.
  save.flush({ status: 'OK', data: 3 });
  let skipped = false;
  wizard.assignToDevices(3).subscribe(first => skipped = first === null);
  pages();
  http.expectOne('rest/private/devices?onlyUnreported=true').flush({ status: 'OK', data: null });
  expect(skipped).toBeTrue();
  http.verify();
});
