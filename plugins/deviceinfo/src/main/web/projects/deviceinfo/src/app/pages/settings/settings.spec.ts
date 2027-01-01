import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { SnackBarService } from 'hmdm-ui-kit';
import { Settings } from './settings';

describe('Device Info settings page ownership', () => {
  it('loads the next page independently and cancels a destroyed page request', () => {
    TestBed.configureTestingModule({ imports: [Settings], providers: [
      provideHttpClient(), provideHttpClientTesting(),
      { provide: SnackBarService, useValue: { success: () => {} } },
    ] }).overrideComponent(Settings, { set: { template: '' } });
    const http = TestBed.inject(HttpTestingController);
    const first = TestBed.createComponent(Settings);
    const old = http.expectOne((r) => r.method === 'GET');
    first.destroy();
    expect(old.cancelled).toBeTrue();
    const next = TestBed.createComponent(Settings);
    const fresh = http.expectOne((r) => r.method === 'GET');
    fresh.flush({ status: 'OK', data: { id: 2, intervalMins: 15, dataPreservePeriod: 7, sendData: false } });
    next.detectChanges();
    expect(next.componentInstance.formGroup.getRawValue().intervalMins).toBe(15);
    next.destroy();
    http.verify();
  });
});
