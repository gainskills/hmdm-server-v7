import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideTranslateService } from '@ngx-translate/core';
import { MAT_DIALOG_DATA, MatDialogRef, SnackBarService } from 'hmdm-ui-kit';
import { INSTALLATION_STATUS_OPTIONS } from '../../../devices/const/installation-status-options.const';
import { ConfigurationService } from '../../../entity/configuration/services/configuration.service';
import { ApplicationConfigDialog } from './application-config-dialog';

describe('ApplicationConfigDialog & ConfigurationService', () => {
  let http: HttpTestingController;
  let dialogRef: jasmine.SpyObj<MatDialogRef<ApplicationConfigDialog>>;

  beforeEach(() => {
    dialogRef = jasmine.createSpyObj<MatDialogRef<ApplicationConfigDialog>>('MatDialogRef', [
      'close',
    ]);
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideTranslateService(),
        ConfigurationService,
        { provide: SnackBarService, useValue: { success: () => {}, error: () => {} } },
        { provide: MatDialogRef, useValue: dialogRef },
        { provide: MAT_DIALOG_DATA, useValue: { versionId: 20 } },
      ],
    });
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    http.verify();
  });

  it('disables save until configurations finish loading and keeps dialog open on backend ERROR', () => {
    const fixture = TestBed.createComponent(ApplicationConfigDialog);
    const dialog = fixture.componentInstance;
    fixture.detectChanges();

    expect(dialog.isSaveDisabled()).toBeTrue();
    dialog.onSave();
    http.expectNone('rest/private/applications/version/configurations');

    http.expectOne('rest/private/applications/version/20/configurations').flush({
      status: 'OK',
      data: [{ configurationId: 30, configurationName: 'Default', action: 1 }],
    });
    fixture.detectChanges();

    expect(dialog.isSaveDisabled()).toBeFalse();

    dialog.onSave();
    http.expectOne('rest/private/applications/version/configurations').flush({
      status: 'ERROR',
      message: 'error.permission.denied',
    });

    expect(dialogRef.close).not.toHaveBeenCalled();
    expect(dialog.saving()).toBeFalse();
    expect(dialog.isSaveDisabled()).toBeFalse();
    dialog.onSave();
    http.expectOne('rest/private/applications/version/configurations').flush({ status: 'OK' });
    expect(dialogRef.close).toHaveBeenCalledWith(true);
  });

  it('blocks saves when the assignment list failed to load', () => {
    const fixture = TestBed.createComponent(ApplicationConfigDialog);
    fixture.detectChanges();
    http.expectOne('rest/private/applications/version/20/configurations').flush({ status: 'ERROR' });
    fixture.detectChanges();
    expect(fixture.componentInstance.isSaveDisabled()).toBeTrue();
  });

  it('uses uppercase backend enum values for installation status filter options', () => {
    expect(INSTALLATION_STATUS_OPTIONS.map((o) => o.value)).toEqual([
      'SUCCESS',
      'VERSION_MISMATCH',
      'FAILURE',
    ]);
  });
});
