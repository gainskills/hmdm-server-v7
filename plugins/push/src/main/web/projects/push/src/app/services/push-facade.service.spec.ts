import { TasksFacadeService } from './tasks-facade.service';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { fakeAsync, TestBed, tick } from '@angular/core/testing';
import { ActivatedRoute } from '@angular/router';
import { Tasks } from '../components/tasks/tasks';
import { TasksDialogService } from './tasks-dialog.service';
import { Messages } from '../components/messages/messages';
import { PushDialogService } from './push-dialog.service';
import { MatDialog, MatDialogRef } from 'hmdm-ui-kit';
import { MessageDialog } from '../components/message-dialog/message-dialog';

it('does not close or automatically replay a rejected push', () => {
  const close = jasmine.createSpy('close');
  TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(),
    { provide: MatDialog, useValue: {} }, { provide: MatDialogRef, useValue: { close } }] });
  const dialog = TestBed.runInInjectionContext(() => new MessageDialog());
  dialog.formGroup.patchValue({ customMessageType: 'custom', deviceNumber: 'field', configurationId: 1, groupId: 2 });
  const http = TestBed.inject(HttpTestingController);
  dialog.onSave();
  http.expectOne('rest/private/plugin-push/send').flush({ status: 'ERROR' });
  expect(close).not.toHaveBeenCalled();
  http.verify();
});

it('loads push history once after restoring the search and applying the device route', fakeAsync(() => {
  TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(),
    { provide: ActivatedRoute, useValue: { snapshot: { queryParams: { deviceNumber: 'field' } } } },
    { provide: PushDialogService, useValue: {} }] });
  const http = TestBed.inject(HttpTestingController);
  const page = TestBed.runInInjectionContext(() => new Messages());
  page.ngOnInit();
  page.tableSearchControl.setValue('saved');
  tick(300);
  const request = http.expectOne('rest/private/plugin-push/search');
  expect(request.request.body).toEqual(jasmine.objectContaining({ deviceFilter: 'field', messageFilter: 'saved' }));
  request.flush({ status: 'OK', data: { items: [], totalItemsCount: 0 } });
  page.tableSearchControl.setValue('now');
  page.searchNow.next();
  const immediate = http.expectOne('rest/private/plugin-push/search');
  expect(immediate.request.body.messageFilter).toBe('now');
  immediate.flush({ status: 'OK', data: { items: [], totalItemsCount: 0 } });
  tick(300);
  http.verify();
}));

it('loads the restored schedule filter once and cancels stale searches on Enter', fakeAsync(() => {
  TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(),
    { provide: TasksDialogService, useValue: {} }] });
  const http = TestBed.inject(HttpTestingController);
  const page = TestBed.runInInjectionContext(() => new Tasks());
  page.ngOnInit();
  page.tableSearchControl.setValue('saved');
  tick(300);
  const url = 'rest/private/plugin-push/searchTasks';
  const first = http.expectOne(url);
  expect(first.request.body.messageFilter).toBe('saved');
  page.tableSearchControl.setValue('new');
  page.searchNow.next();
  expect(first.cancelled).toBeTrue();
  http.expectOne(url).flush({ status: 'ERROR' });
  expect(page.isLoadingTasks()).toBeFalse();
  page.searchNow.next();
  http.expectOne(url).flush({ status: 'OK', data: { items: [], totalItemsCount: 0 } });
  tick(300);
  http.verify();
}));

it('returns to the last valid schedule page after deleting its only row', () => {
  TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
  const http = TestBed.inject(HttpTestingController);
  const facade = TestBed.inject(TasksFacadeService);
  const url = 'rest/private/plugin-push/searchTasks';
  facade.updatePage({ pageIndex: 1, pageSize: 50, length: 51 });
  http.expectOne(url).flush({ status: 'OK', data: { items: [], totalItemsCount: 50 } });
  const retry = http.expectOne(url);
  expect(retry.request.body.pageNum).toBe(1);
  retry.flush({ status: 'OK', data: { items: [{ id: 42 }], totalItemsCount: 50 } });
  expect(facade.pageIndex()).toBe(0);
  expect(facade.tasks()[0].id).toBe(42);
  facade.searchTasks();
  const next = http.expectOne(url);
  expect(next.request.body.pageNum).toBe(1);
  next.flush({ status: 'OK', data: { items: [], totalItemsCount: 0 } });
  http.verify();
});
