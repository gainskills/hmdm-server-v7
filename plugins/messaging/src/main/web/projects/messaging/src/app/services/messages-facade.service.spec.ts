import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { fakeAsync, TestBed, tick } from '@angular/core/testing';
import { ActivatedRoute } from '@angular/router';
import { Messaging } from '../pages/messaging/messaging';
import { MessagesDialogService } from './messages-dialog.service';
import { MatDialog, MatDialogRef } from 'hmdm-ui-kit';
import { MessageDialog } from '../components/message-dialog/message-dialog';

describe('Messaging searches', () => {
  it('keeps a rejected draft and closes only after explicit successful resubmission', () => {
    const close = jasmine.createSpy('close');
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(),
      { provide: MatDialog, useValue: {} }, { provide: MatDialogRef, useValue: { close } }] });
    const dialog = TestBed.runInInjectionContext(() => new MessageDialog());
    dialog.formGroup.patchValue({ message: 'draft', deviceNumber: 'field', configurationId: 1, groupId: 2 });
    const http = TestBed.inject(HttpTestingController);
    const send = 'rest/private/plugin-messaging/send';
    dialog.onSave();
    dialog.onSave();
    http.expectOne(send).flush({ status: 'ERROR' });
    expect(close).not.toHaveBeenCalled();
    expect(dialog.formGroup.controls.message.value).toBe('draft');
    dialog.onSave();
    http.expectOne(send).flush({ status: 'OK' });
    expect(close).toHaveBeenCalledOnceWith(true);
    http.verify();
  });
  for (const deviceNumber of [undefined, 'Field']) {
    it(`combines restored filters with device route ${deviceNumber} before searching`, fakeAsync(() => {
      TestBed.configureTestingModule({
        providers: [
          provideHttpClient(),
          provideHttpClientTesting(),
          { provide: ActivatedRoute, useValue: { snapshot: { queryParams: { deviceNumber } } } },
          { provide: MessagesDialogService, useValue: {} },
        ],
      });
      const http = TestBed.inject(HttpTestingController);
      const page = TestBed.runInInjectionContext(() => new Messaging());
      const url = 'rest/private/plugin-messaging/search';
      page.ngOnInit();
      page.tableSearchControl.setValue('saved text');
      page.formGroup.patchValue({ deviceFilter: 'saved', status: 0 });
      tick(300);
      const first = http.expectOne(url);
      expect(first.request.body.deviceFilter).toBe(deviceNumber ?? 'saved');
      expect(first.request.body.messageFilter).toBe('saved text');
      expect(first.request.body.status).toBe(0);
      expect(first.request.body.sortValue).toBe('createTime');
      expect(page.activeFiltersCount()).toBe(2);
      page.tableSearchControl.setValue('new');
      page.searchNow.next();
      expect(first.cancelled).toBeTrue();
      expect(page.isLoadingMessages()).toBeTrue();
      http.expectOne(url).flush({ status: 'OK', data: { items: [{ id: 2 }], totalItemsCount: 1 } });
      expect(page.isLoadingMessages()).toBeFalse();
      tick(300);
      http.verify();
    }));
  }
});
