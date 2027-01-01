import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { ActivatedRoute, provideRouter } from '@angular/router';
import { MatDialog } from '@angular/material/dialog';
import { SnackBarService } from 'hmdm-ui-kit';
import { ConfigurationAppsFacadeService } from './configuration-applications-facade.service';
import { ConfigurationDetailsFacadeService } from './configuration-details-facade.service';
import { ConfigurationDetails } from '../pages/configuration-details/configuration-details';
import { UserStateService } from '../../shared/services/user-state.service';
import { TUserDTO } from '../../entity/user/types/user-dto.type';

describe('Configuration editor request ownership', () => {
  function setup() {
    const snack = jasmine.createSpyObj('snack', ['error', 'success', 'info']);
    TestBed.configureTestingModule({ providers: [
      provideHttpClient(), provideHttpClientTesting(), provideRouter([]),
      { provide: SnackBarService, useValue: snack },
      { provide: MatDialog, useValue: {} },
      { provide: ActivatedRoute, useValue: { snapshot: { paramMap: { get: () => '1' } } } },
    ] });
    const users = TestBed.inject(UserStateService);
    users.setCurrentUser({ id: 7, customerId: 1 } as TUserDTO);
    const details = TestBed.inject(ConfigurationDetailsFacadeService);
    const apps = TestBed.inject(ConfigurationAppsFacadeService);
    const page = TestBed.runInInjectionContext(() => new ConfigurationDetails());
    const http = TestBed.inject(HttpTestingController);
    TestBed.tick();
    for (const r of http.match((r) => r.url.includes('applications/search'))) r.flush({ status: 'OK', data: [] });
    for (const r of http.match('rest/private/configurations/list')) r.flush({ status: 'OK', data: [] });
    return { users, details, apps, page, http };
  }

  for (const failure of [false, true]) {
    it(`does not save assignments before a successful applications load (failure=${failure})`, () => {
      const f = setup();
      f.details.setCurrentConfigurationId(1); TestBed.tick();
      f.http.expectOne('rest/private/configurations/1').flush({ status: 'OK', data: { id: 1, name: 'One' } });
      const applications = f.http.expectOne('rest/private/configurations/applications/1');
      if (failure) applications.flush({ status: 'ERROR', message: 'load.failed' });
      f.page.onSave();
      f.http.expectNone((r) => r.method === 'PUT');
      if (!failure) applications.flush({ status: 'OK', data: [{ id: 5, name: 'App', action: 1 }] });
      f.http.verify();
    });
  }

  it('cancels obsolete assignment reads and clears the catalog on customer changes', () => {
    const f = setup();
    f.details.setCurrentConfigurationId(1); TestBed.tick();
    const old = f.http.expectOne('rest/private/configurations/applications/1');
    f.http.expectOne('rest/private/configurations/1').flush({ status: 'OK', data: { id: 1 } });
    f.details.setCurrentConfigurationId(2); TestBed.tick();
    expect(old.cancelled).toBeTrue();
    f.http.expectOne('rest/private/configurations/2').flush({ status: 'OK', data: { id: 2 } });
    f.http.expectOne('rest/private/configurations/applications/2').flush({ status: 'OK', data: [{ id: 8 }] });
    expect(f.apps.applications().map((a) => a.id)).toEqual([8]);
    f.users.setCurrentUser({ id: 7, customerId: 2 } as TUserDTO); TestBed.tick();
    expect(f.apps.applications()).toEqual([]);
    expect(f.apps.applicationsOptions()).toEqual([]);
    const catalog = f.http.expectOne((r) => r.url.includes('applications/search'));
    catalog.flush({ status: 'OK', data: [{ id: 9, name: 'New tenant' }] });
    expect(f.apps.applicationsOptions().map((a) => a.value.id)).toEqual([9]);
    f.http.expectOne('rest/private/configurations/list').flush({ status: 'OK', data: [] });
    f.http.verify();
  });

  it('does not let a late save replace another editor or clear later edits', () => {
    const f = setup();
    f.details.setCurrentConfigurationId(1); TestBed.tick();
    f.http.expectOne('rest/private/configurations/1').flush({ status: 'OK', data: { id: 1 } });
    f.http.expectOne('rest/private/configurations/applications/1').flush({ status: 'OK', data: [] });
    f.details.saveConfiguration({ id: 1 } as any);
    const saved = f.http.expectOne((r) => r.method === 'PUT');
    f.details.setCurrentConfigurationId(2); TestBed.tick();
    f.http.expectOne('rest/private/configurations/2').flush({ status: 'OK', data: { id: 2 } });
    f.http.expectOne('rest/private/configurations/applications/2').flush({ status: 'OK', data: [] });
    f.details.markUnsavedChanges();
    saved.flush({ status: 'OK', data: { id: 1 } });
    expect(f.details.configurationId()).toBe(2);
    expect(f.details.currentConfiguration()?.id).toBe(2);
    expect(f.details.hasUnsavedChanges()).toBeTrue();
    f.http.verify();
  });

  it('saves loaded assignments once and keeps changes made while saving', () => {
    const f = setup();
    f.details.setCurrentConfigurationId(1); TestBed.tick();
    f.http.expectOne('rest/private/configurations/1').flush({ status: 'OK', data: { id: 1, name: 'Original' } });
    f.http.expectOne('rest/private/configurations/applications/1').flush({ status: 'OK', data: [{ id: 5, action: 1 }] });
    f.page.onSave(); f.page.onSave();
    const save = f.http.expectOne((r) => r.method === 'PUT');
    expect(save.request.body.applications.map((a: any) => a.id)).toEqual([5]);
    f.details.setConfigurationCommon({ name: 'Newer edits' } as any);
    save.flush({ status: 'OK', data: { id: 1, name: 'Original' } });
    expect(f.details.currentConfiguration()?.name).toBe('Newer edits');
    expect(f.details.hasUnsavedChanges()).toBeTrue();
    expect(f.details.isSaving()).toBeFalse();
    f.http.expectOne('rest/private/configurations/list').flush({ status: 'OK', data: [] });
    f.http.verify();
  });

  it('keeps a newly created identity and newer assignments for the next save', () => {
    const f = setup();
    f.details.setCurrentConfigurationId(null); TestBed.tick();
    f.details.setConfigurationCommon({ name: 'First draft' } as any);
    f.page.onSave();
    const create = f.http.expectOne((r) => r.method === 'PUT');
    expect(create.request.body.id).toBeUndefined();
    f.details.setConfigurationCommon({ name: 'Newer draft' } as any);
    f.apps.addApplication({ id: 5, name: 'New assignment', action: 1 } as any);
    create.flush({ status: 'OK', data: { id: 10, name: 'First draft' } });
    TestBed.tick();
    expect(f.details.configurationId()).toBe(10);
    expect(f.details.currentConfiguration()?.name).toBe('Newer draft');
    expect(f.details.hasUnsavedChanges()).toBeTrue();
    expect(f.apps.applications().map((a) => a.id)).toEqual([5]);
    f.http.expectNone('rest/private/configurations/applications/10');
    f.page.onSave();
    const update = f.http.expectOne((r) => r.method === 'PUT');
    expect(update.request.body.id).toBe(10);
    expect(update.request.body.name).toBe('Newer draft');
    expect(update.request.body.applications.map((a: any) => a.id)).toEqual([5]);
    update.flush({ status: 'OK', data: { id: 10, name: 'Newer draft' } });
    for (const r of f.http.match('rest/private/configurations/list')) r.flush({ status: 'OK', data: [] });
    f.http.verify();
  });

  it('clears a cancelled assignments spinner when opening a new editor', () => {
    const f = setup();
    f.details.setCurrentConfigurationId(1); TestBed.tick();
    f.http.expectOne('rest/private/configurations/1').flush({ status: 'OK', data: { id: 1 } });
    const assignments = f.http.expectOne('rest/private/configurations/applications/1');
    expect(f.apps.isLoadingApplications()).toBeTrue();
    f.details.setCurrentConfigurationId(null); TestBed.tick();
    f.details.setCurrentConfigurationId(null); TestBed.tick();
    expect(assignments.cancelled).toBeTrue();
    expect(f.apps.applicationsReady()).toBeTrue();
    expect(f.apps.isLoadingApplications()).toBeFalse();
    expect(f.apps.applications()).toEqual([]);
    f.http.verify();
  });
});
