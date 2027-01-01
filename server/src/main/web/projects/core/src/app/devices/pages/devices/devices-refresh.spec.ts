import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { fakeAsync, TestBed, tick } from '@angular/core/testing';
import { MAT_DIALOG_DATA, MatDialog, MatDialogRef } from '@angular/material/dialog';
import { DevicesFormDialog } from '../../components/devices-form-dialog/devices-form-dialog';
import { MatPaginator } from '@angular/material/paginator';
import { By } from '@angular/platform-browser';
import { provideTranslateService } from '@ngx-translate/core';
import { of } from 'rxjs';
import { AuthService } from '../../../shared/services/auth.service';
import { DevicesForm } from '../../components/search-devices-form/devices-form';
import { LicenseService } from '../../../auth/services/license.service';
import { TUserDTO } from '../../../entity/user/types/user-dto.type';
import { ConfigurationService } from '../../../shared/services/configuration.service';
import { GroupService } from '../../../shared/services/group.service';
import { SettingsFacadeService } from '../../../shared/services/settings-facade.service';
import { UserStateService } from '../../../shared/services/user-state.service';
import { DeviceTableConfig } from '../../configuration/devices-table.config';
import { DevicesFacadeService } from '../../services/devices-facade.service';
import { Devices } from './devices';

describe('Devices visible refresh', () => {
  const url = 'rest/private/devices/search';
  const response = { status: 'OK', data: { devices: { items: [{ id: 7 }], totalItemsCount: 100 }, configurations: {} } };
  const user = { id: 1, customerId: 1, userRole: {} } as TUserDTO;

  function openPage(renderPage = false) {
    const settings = signal({ title: 'Number' });
    const hidden = spyOnProperty(document, 'hidden').and.returnValue(false);
    const setHidden = (value: boolean) => {
      hidden.and.returnValue(value);
      document.dispatchEvent(new Event('visibilitychange'));
      tick();
    };
    TestBed.configureTestingModule({ providers: [
      provideHttpClient(), provideHttpClientTesting(),
      provideTranslateService(),
      { provide: AuthService, useValue: { hasPermission: () => false } },
      { provide: GroupService, useValue: { allGroups: () => [] } },
      { provide: ConfigurationService, useValue: { allConfigurations: () => [] } },
      { provide: SettingsFacadeService, useValue: { fetchSettings: () => {
        settings.set({ title: 'Number' });
        return of({});
      } } },
      { provide: LicenseService, useValue: { pluginLicenseKeyData: () => ({}), refreshLicenses: () => {} } },
      { provide: DeviceTableConfig, useValue: { getConfig: () => ({
        columns: [{ field: 'number', title: settings().title, sortable: true }],
        paginator: { pageSize: 50, pageSizeOptions: [10, 20, 50] },
      }) } },
      { provide: MatDialog, useValue: {} },
    ] });
    if (!renderPage) TestBed.overrideComponent(Devices, { set: { template: '', imports: [] } });
    const users = TestBed.inject(UserStateService);
    users.setCurrentUser(user);
    const http = TestBed.inject(HttpTestingController);
    const fixture = TestBed.createComponent(Devices);
    TestBed.tick();
    http.expectOne(url).flush(response);
    return { fixture, http, users, setHidden, devices: TestBed.inject(DevicesFacadeService) };
  }

  it('keeps the submitted device available after the server rejects creation', () => {
    const close = jasmine.createSpy('close');
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(),
      { provide: MAT_DIALOG_DATA, useValue: null }, { provide: MatDialog, useValue: {} },
      { provide: MatDialogRef, useValue: { close } }] });
    const dialog = TestBed.runInInjectionContext(() => new DevicesFormDialog());
    dialog.onFormChange({ number: 'field', groups: [2], configurationId: 1, phone: '', imei: '',
      description: null, custom1: null, custom2: null, custom3: null });
    dialog.onSave();
    const http = TestBed.inject(HttpTestingController);
    const request = http.expectOne('rest/private/devices');
    expect(request.request.body.groups).toEqual([{ id: 2 }]);
    request.flush({ status: 'ERROR' });
    expect(close).not.toHaveBeenCalled();
    expect(dialog.formData?.number).toBe('field');
    http.verify();
  });

  it('returns to the last available page after deletion and refreshes that page', fakeAsync(() => {
    const { fixture, http, devices } = openPage(true);
    TestBed.tick();
    const paginator = fixture.debugElement.query(By.directive(MatPaginator)).componentInstance as MatPaginator;
    paginator.nextPage();
    http.expectOne(url).flush(response);
    TestBed.tick();
    expect(paginator.pageIndex).toBe(1);
    devices.deleteSelectedDevices([7]);
    http.expectOne('rest/private/devices/deleteBulk').flush({ status: 'OK' });
    const empty = http.expectOne(url);
    expect(empty.request.body.pageNum).toBe(2);
    empty.flush({ status: 'OK', data: { devices: { items: [], totalItemsCount: 50 }, configurations: {} } });
    const corrected = http.expectOne(url);
    expect(corrected.request.body.pageNum).toBe(1);
    corrected.flush({ status: 'OK', data: { devices: { items: [{ id: 8 }], totalItemsCount: 50 }, configurations: {} } });
    TestBed.tick();
    expect(paginator.pageIndex).toBe(0);
    expect(devices.data()[0].id).toBe(8);
    tick(120_000);
    const refresh = http.expectOne(url);
    expect(refresh.request.body.pageNum).toBe(1);
    refresh.flush(response);
    fixture.destroy();
    http.verify();
  }));

  it('keeps the active sort when deletion refreshes column settings', fakeAsync(() => {
    const { fixture, http, devices } = openPage(true);
    TestBed.tick();
    fixture.nativeElement.querySelector('button.table-sort').click();
    http.expectOne(url).flush(response);
    TestBed.tick();
    devices.deleteSelectedDevices([7]);
    http.expectOne('rest/private/devices/deleteBulk').flush({ status: 'OK' });
    const refresh = http.expectOne(url);
    expect(refresh.request.body).toEqual(jasmine.objectContaining({ sortBy: 'NUMBER', sortDir: 'asc' }));
    refresh.flush(response);
    TestBed.tick();
    expect(fixture.nativeElement.querySelector('th').getAttribute('aria-sort')).toBe('ascending');
    fixture.destroy();
    http.verify();
  }));

  it('requests the first page when sorting from a later page', fakeAsync(() => {
    const { fixture, http } = openPage(true);
    TestBed.tick();
    const paginator = fixture.debugElement.query(By.directive(MatPaginator)).componentInstance as MatPaginator;
    paginator.nextPage();
    const second = http.expectOne(url);
    expect(second.request.body.pageNum).toBe(2);
    second.flush(response);
    TestBed.tick();
    fixture.nativeElement.querySelector('button.table-sort').click();
    TestBed.tick();
    const sorted = http.expectOne(url);
    expect(paginator.pageIndex).toBe(0);
    expect(sorted.request.body).toEqual(jasmine.objectContaining({ pageNum: 1, sortBy: 'NUMBER', sortDir: 'asc' }));
    sorted.flush(response);
    fixture.destroy();
    http.verify();
  }));

  it('clears the sort indicator and request sort together on customer switch', fakeAsync(() => {
    const { fixture, http, users } = openPage(true);
    TestBed.tick();
    fixture.nativeElement.querySelector('button.table-sort').click();
    http.expectOne(url).flush(response);
    TestBed.tick();
    const header = () => fixture.nativeElement.querySelector('th').getAttribute('aria-sort');
    expect(header()).toBe('ascending');
    users.setCurrentUser({ ...user, customerId: 2 });
    TestBed.tick();
    const switched = http.expectOne(url);
    expect(switched.request.body.sortBy).toBeNull();
    switched.flush(response);
    TestBed.tick();
    expect(header()).toBeNull();
    fixture.destroy();
    http.verify();
  }));

  it('submits the visible term immediately on Enter, including repeated searches', fakeAsync(() => {
    spyOn(Storage.prototype, 'getItem').and.returnValue(null);
    spyOn(Storage.prototype, 'setItem');
    const { fixture, http } = openPage(true);
    const input = fixture.nativeElement.querySelector('input.table-control') as HTMLInputElement;
    input.value = 'tablet';
    input.dispatchEvent(new Event('input'));
    for (let attempt = 0; attempt < 2; attempt++) {
      input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }));
      const search = http.expectOne(url);
      expect(search.request.body.value).toBe('tablet');
      search.flush(response);
      tick(1100);
      http.expectNone(url);
    }
    fixture.destroy();
    http.verify();
  }));

  it('uses the new table defaults when returning from a later page', fakeAsync(() => {
    const { fixture, http, devices } = openPage();
    devices.updatePage({ pageIndex: 3, pageSize: 10, length: 100 });
    http.expectOne(url).flush(response);
    fixture.destroy();
    const reopened = TestBed.createComponent(Devices);
    TestBed.tick();
    const first = http.expectOne(url);
    expect(first.request.body).toEqual(jasmine.objectContaining({ pageNum: 1, pageSize: 50 }));
    first.flush(response);
    reopened.destroy();
    http.verify();
  }));

  it('drops unsaved filters when leaving before the persistence debounce', fakeAsync(() => {
    const storage = new Map<string, string>();
    spyOn(Storage.prototype, 'getItem').and.callFake(key => storage.get(key) ?? null);
    spyOn(Storage.prototype, 'setItem').and.callFake((key, value) => storage.set(key, value));
    const { fixture, http } = openPage(true);
    const filters = fixture.debugElement.query(By.directive(DevicesForm)).componentInstance as DevicesForm;
    filters.devicesForm.patchValue({ groupId: 17 });
    tick(250);
    fixture.destroy();
    tick(500);
    const reopened = TestBed.createComponent(Devices);
    TestBed.tick();
    const first = http.expectOne(url);
    expect(reopened.componentInstance.activeFiltersCnt()).toBe(0);
    expect(first.request.body.groupId ?? null).toBeNull();
    first.flush(response);
    reopened.destroy();
    http.verify();
  }));

  it('isolates visible and saved filters across switches while restoring same-customer reloads', fakeAsync(() => {
    const storage = new Map<string, string>();
    spyOn(Storage.prototype, 'getItem').and.callFake(key => storage.get(key) ?? null);
    spyOn(Storage.prototype, 'setItem').and.callFake((key, value) => storage.set(key, value));
    const { fixture, http, users } = openPage(true);
    const input = fixture.nativeElement.querySelector('input.table-control') as HTMLInputElement;
    const filters = fixture.debugElement.query(By.directive(DevicesForm)).componentInstance as DevicesForm;
    input.value = 'new';
    input.dispatchEvent(new Event('input'));
    filters.devicesForm.patchValue({ groupId: 17, configurationId: 23 });
    tick(600);
    fixture.destroy();
    const reload = TestBed.createComponent(Devices);
    TestBed.tick();
    const restored = http.expectOne(url);
    expect(restored.request.body).toEqual(jasmine.objectContaining({ value: 'new', groupId: 17, configurationId: 23 }));
    restored.flush(response);
    reload.nativeElement.querySelector('input.table-control').dispatchEvent(new Event('input'));
    users.setCurrentUser({ ...user, customerId: 2 });
    TestBed.tick();
    const switched = http.expectOne(url);
    expect(switched.request.body.value).toBe('');
    expect(switched.request.body.groupId ?? null).toBeNull();
    expect(switched.request.body.configurationId ?? null).toBeNull();
    switched.flush(response);
    tick(1500);
    http.expectNone(url);
    expect(reload.nativeElement.querySelector('input.table-control').value).toBe('');
    const form = reload.debugElement.query(By.directive(DevicesForm)).componentInstance as DevicesForm;
    expect(form.devicesForm.value.groupId).toBeNull();
    expect(form.devicesForm.value.configurationId).toBeNull();
    expect(reload.componentInstance.activeFiltersCnt()).toBe(0);
    reload.destroy();
    const other = TestBed.createComponent(Devices);
    TestBed.tick();
    const clean = http.expectOne(url);
    expect(clean.request.body.value).toBe('');
    expect(clean.request.body.groupId ?? null).toBeNull();
    expect(clean.request.body.configurationId ?? null).toBeNull();
    clean.flush(response);
    users.setCurrentUser(user);
    TestBed.tick();
    const returning = http.expectOne(url);
    expect(returning.request.body).toEqual(jasmine.objectContaining({ value: 'new', groupId: 17, configurationId: 23 }));
    returning.flush(response);
    tick(1500);
    http.expectNone(url);
    other.destroy();
    http.verify();
  }));

  it('uses the remaining time after a short absence and stops on destroy', fakeAsync(() => {
    const { fixture, http, setHidden } = openPage();
    tick(30_000);
    setHidden(true);
    tick(60_000);
    http.expectNone(url);
    setHidden(false);
    tick(29_999);
    http.expectNone(url);
    tick(1);
    const refresh = http.expectOne(url);
    setHidden(true);
    setHidden(false);
    tick(120_000);
    http.expectNone(url);
    fixture.destroy();
    expect(refresh.cancelled).toBeTrue();
    tick(240_000);
    setHidden(true);
    setHidden(false);
    http.verify();
  }));

  it('resumes once when stale and gives a slow manual search priority and a fresh deadline', fakeAsync(() => {
    const { fixture, http, devices, setHidden } = openPage();
    setHidden(true);
    tick(300_000);
    http.expectNone(url);
    setHidden(false);
    const refresh = http.expectOne(url);
    devices.updateSearchData('new');
    devices.searchDevices();
    expect(refresh.cancelled).toBeTrue();
    const manual = http.expectOne(url);
    setHidden(true);
    setHidden(false);
    tick(150_000);
    http.expectNone(url);
    manual.flush(response);
    tick(119_999);
    http.expectNone(url);
    tick(1);
    const next = http.expectOne(url);
    expect(next.request.body.value).toBe('new');
    next.flush(response);
    fixture.destroy();
    http.verify();
  }));

  it('paces failed attempts without treating them as successful loads', fakeAsync(() => {
    const { fixture, http, devices, setHidden } = openPage();
    tick(120_000);
    http.expectOne(url).error(new ProgressEvent('error'));
    expect(devices.data()[0].id).toBe(7);
    tick(119_999);
    http.expectNone(url);
    tick(1);
    http.expectOne(url).flush({ ...response, status: 'ERROR' });
    setHidden(true);
    tick(1000);
    setHidden(false);
    http.expectOne(url).flush(response);
    fixture.destroy();
    http.verify();
  }));

  it('resets timing for a new customer and ignores late refreshes after logout', fakeAsync(() => {
    const { fixture, http, devices, users } = openPage();
    tick(90_000);
    users.setCurrentUser({ ...user, customerId: 2 });
    TestBed.tick();
    http.expectOne(url).flush(response);
    tick(119_999);
    http.expectNone(url);
    tick(1);
    const refresh = http.expectOne(url);
    users.setCurrentUser(null);
    if (!refresh.cancelled) refresh.flush(response);
    TestBed.tick();
    expect(devices.data()).toEqual([]);
    tick(240_000);
    fixture.destroy();
    http.verify();
  }));
});
