import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { SettingsFacadeService } from '../../../shared/services/settings-facade.service';
import { UserStateService } from '../../../shared/services/user-state.service';
import { ApplicationsSearchFormConfig } from '../../configuration/applications-search-form.config';
import { ApplicationsTableConfig } from '../../configuration/applications-table.config';
import { ApplicationDialogService } from '../../services/application-dialog.service';
import { ApplicationFacadeService } from '../../services/application-facade.service';
import { Applications } from './applications';

it('loads applications on entry and filters system apps without another request', () => {
  TestBed.configureTestingModule({
    providers: [
      provideHttpClient(),
      provideHttpClientTesting(),
      { provide: SettingsFacadeService, useValue: { fetchStorageLimit: () => of(null) } },
      { provide: UserStateService, useValue: { currentUser: () => ({ customerId: 1 }), session: () => 1 } },
    ],
  }).overrideComponent(Applications, {
    set: {
      template: '',
      imports: [],
      providers: [
        ApplicationsSearchFormConfig,
        ApplicationFacadeService,
        { provide: ApplicationDialogService, useValue: {} },
        { provide: ApplicationsTableConfig, useValue: { getConfig: () => ({}) } },
      ],
    },
  });
  const page = TestBed.createComponent(Applications);
  page.detectChanges();
  const http = TestBed.inject(HttpTestingController);
  const facade = page.debugElement.injector.get(ApplicationFacadeService);
  http.expectOne('rest/private/applications/search').flush({
    status: 'OK',
    data: [{ id: 1 }, { id: 2, system: true }],
  });
  expect(facade.applicationsTable().map(app => app.id)).toEqual([1]);
  page.componentInstance.formGroup.controls.showSystem.setValue(true);
  expect(facade.applicationsTable().length).toBe(2);
  http.verify();
});
