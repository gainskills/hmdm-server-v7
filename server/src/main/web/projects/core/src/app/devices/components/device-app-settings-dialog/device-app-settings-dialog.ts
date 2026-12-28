import {
  Component,
  computed,
  inject,
  OnInit,
  signal,
  ChangeDetectionStrategy,
} from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import {
  DialogBase,
  DialogCommonButtons,
  DialogTemplate,
  LoaderDirective,
  MAT_DIALOG_DATA,
  MatButtonModule,
  MatIconModule,
  Table,
  TextInputComponent,
  TranslatePipe,
} from 'hmdm-ui-kit';
import { filter, finalize, take } from 'rxjs';
import { ConfigurationAppsFacadeService } from '../../../configurations/services/configuration-applications-facade.service';
import { TConfigurationAppSettingsFormValue } from '../../../configurations/types/configuration-app-settings-form.type';
import { TAppSettingsDTO } from '../../../entity/configuration/types/app-settings-dto.type';
import { DevicesService } from '../../../entity/device/services/devices.service';
import { SnackBarService } from '../../../shared/services/snack-bar.service';
import { DeviceAppSettingsTableConfig } from '../../configuration/device-app-settings-table.config';
import { TDevice } from '../../types/device.type';
import {
  DeviceAppSettingDialog,
  TDeviceAppSettingDialogData,
} from '../device-app-setting-dialog/device-app-setting-dialog';

// Application settings set for a single device: they override the configuration's settings
@Component({
  selector: 'core-device-app-settings-dialog',
  templateUrl: './device-app-settings-dialog.html',
  styleUrl: './device-app-settings-dialog.scss',
  changeDetection: ChangeDetectionStrategy.Eager,
  imports: [
    DialogTemplate,
    DialogCommonButtons,
    Table,
    TextInputComponent,
    ReactiveFormsModule,
    MatButtonModule,
    MatIconModule,
    TranslatePipe,
    LoaderDirective,
  ],
})
export class DeviceAppSettingsDialog extends DialogBase implements OnInit {
  private readonly devicesService = inject(DevicesService);
  private readonly appsFacadeService = inject(ConfigurationAppsFacadeService);
  private readonly snackBarService = inject(SnackBarService);
  private readonly tableConfigService = inject(DeviceAppSettingsTableConfig);

  readonly device: TDevice = inject(MAT_DIALOG_DATA);

  private readonly settings = signal<TAppSettingsDTO[]>([]);

  isLoading = signal(false);
  isSaving = signal(false);
  searchControl = new FormControl('', { nonNullable: true });

  private readonly searchTerm = toSignal(this.searchControl.valueChanges, { initialValue: '' });

  tableConfig = this.tableConfigService.getConfig({
    onEdit: (setting) => this.openSettingDialog(setting),
    onDelete: (setting) => this.settings.update((items) => items.filter((s) => s !== setting)),
  });

  tableData = computed(() => {
    const term = this.searchTerm().toLowerCase();
    const settings = [...this.settings()].sort((a, b) =>
      (a.applicationPkg || '').localeCompare(b.applicationPkg || ''),
    );

    if (!term) {
      return settings;
    }

    return settings.filter((s) =>
      [s.applicationPkg, s.applicationName, s.name, s.value, s.comment].some((field) =>
        field?.toLowerCase().includes(term),
      ),
    );
  });

  ngOnInit(): void {
    this.isLoading.set(true);
    this.devicesService
      .getApplicationSettings(this.device.id!)
      .pipe(
        take(1),
        finalize(() => this.isLoading.set(false)),
      )
      .subscribe((response) => {
        if (response.status === 'OK') {
          this.settings.set(response.data || []);
        }
      });
  }

  onAddClick(): void {
    this.openSettingDialog();
  }

  override onSave(): void {
    this.isSaving.set(true);
    this.devicesService
      .saveApplicationSettings(this.device.id!, this.settings())
      .pipe(
        take(1),
        finalize(() => this.isSaving.set(false)),
      )
      .subscribe((response) => {
        // Errors are shown by the response interceptor
        if (response.status === 'OK') {
          this.snackBarService.success('success.operation.completed');
          this.dialogRef.close(true);
        }
      });
  }

  private openSettingDialog(setting?: TAppSettingsDTO): void {
    const data: TDeviceAppSettingDialogData = { setting, settings: this.settings() };

    this.dialog
      .open(DeviceAppSettingDialog, { width: '600px', data, autoFocus: false })
      .afterClosed()
      .pipe(take(1), filter(Boolean))
      .subscribe((value: TConfigurationAppSettingsFormValue) => {
        const application = value.applicationId
          ? this.appsFacadeService.getApplicationById(value.applicationId)
          : null;

        if (!application) {
          return;
        }

        const updated: TAppSettingsDTO = {
          type: 'STRING',
          ...setting,
          ...value,
          applicationId: application.id,
          applicationName: application.name,
          applicationPkg: application.pkg,
          lastUpdate: new Date().getTime(),
        };

        this.settings.update((items) =>
          setting ? items.map((s) => (s === setting ? updated : s)) : [...items, updated],
        );
      });
  }
}
