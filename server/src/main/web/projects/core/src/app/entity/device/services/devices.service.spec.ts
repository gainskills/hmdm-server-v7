import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { DevicesService } from './devices.service';

it('preserves the server error instead of dereferencing missing device data', () => {
  TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
  TestBed.inject(DevicesService).getAllDevices({ pageNum: 1, pageSize: 10, sortBy: null, sortDir: 'asc' })
    .subscribe({ next: () => fail('expected rejection'), error: error => expect(error.message).toBe('search failed') });
  TestBed.inject(HttpTestingController).expectOne('rest/private/devices/search').flush({ status: 'ERROR', message: 'search failed' });
});

it('shows the installed launcher version and leaves it blank when the device has not reported it', () => {
  TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
  const launcher = { configurationId: 1, launcherPkg: 'com.example.launcher', launcherVersion: '7.0' };
  const http = TestBed.inject(HttpTestingController);
  TestBed.inject(DevicesService).getAllDevices({ pageNum: 1, pageSize: 10, sortBy: null, sortDir: 'asc' }).subscribe(({ data }) => {
    expect(data.items.map((device) => device.launcherVersion)).toEqual(['6.4', undefined]);
  });
  http.expectOne('rest/private/devices/search').flush({
    status: 'OK',
    data: {
      configurations: { 1: { id: 1 } },
      devices: {
        items: [
          { ...launcher, info: { applications: [{ pkg: 'other.app', version: '2.0' }, { pkg: launcher.launcherPkg, version: '6.4' }] } },
          launcher,
        ],
        totalItemsCount: 2,
      },
    },
  });
  http.verify();
});
