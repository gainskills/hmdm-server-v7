import { Component, effect, inject, OnInit, ChangeDetectionStrategy } from '@angular/core';
import { ReactiveFormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatDividerModule } from '@angular/material/divider';
import { MatIconModule } from '@angular/material/icon';
import { TranslatePipe } from '@ngx-translate/core';
import { BaseComponent, Checkbox, Selector, TOption } from 'hmdm-ui-kit';
import { take } from 'rxjs';
import { DevicesFacadeService } from '../../../devices/services/devices-facade.service';
import { TDevicesSettingsDTO } from '../../../entity/settings/types/devices-settings-dto.type';
import { SettingsFacadeService } from '../../../shared/services/settings-facade.service';
import { DevicesSettingsFormConfig } from '../../configuration/devices-settings-form.config';
import { DEVICES_SETTING_COLUMNS } from '../../const/devices-setting-columns.const';
import { DevicesSettingsFacadeService } from '../../services/devices-settings-facade.service';
import { RoleFacadeService } from '../../services/role-facade.service';

@Component({
  selector: 'core-devices-table',
  templateUrl: './devices-table.html',
  styleUrl: './devices-table.scss',
  changeDetection: ChangeDetectionStrategy.Eager,
  imports: [
    MatCardModule,
    MatButtonModule,
    MatDividerModule,
    MatIconModule,
    TranslatePipe,
    Selector,
    ReactiveFormsModule,
    Checkbox,
  ],
})
export class DevicesTable extends BaseComponent implements OnInit {
  private readonly devicesSettingsFormConfig = inject(DevicesSettingsFormConfig);
  private readonly settingsFacadeService = inject(SettingsFacadeService);
  private readonly roleFacadeService = inject(RoleFacadeService);
  private readonly devicesSettingsFacadeService = inject(DevicesSettingsFacadeService);
  private readonly devicesFacadeService = inject(DevicesFacadeService);

  private settingsData: TDevicesSettingsDTO | null = null;
  private initialized = false;

  settings = this.settingsFacadeService.settings;
  formGroup = this.devicesSettingsFormConfig.getFormGroup();
  columns = DEVICES_SETTING_COLUMNS;
  roleOptions = this.roleFacadeService.roleOptions;

  constructor() {
    super();

    effect(() => {
      const roles = this.roleOptions();

      if (roles.length > 0 && !this.initialized) {
        this.initialized = true;
        this.initRole(roles);
      }
    });
  }

  ngOnInit(): void {
    this.formGroup.controls.roleId.valueChanges.pipe(this.untilDestroyed()).subscribe(() => {
      const roleId = this.formGroup.controls.roleId.value;

      if (roleId) {
        this.loadSettingsByRole(roleId);
      }
    });
  }

  onSave(): void {
    const formValue = this.formGroup.value;
    this.devicesSettingsFacadeService
      .updateDevicesSettings({
        ...this.settingsData!,
        ...formValue,
      })
      .pipe(take(1))
      .subscribe((ok) => {
        if (ok) {
          this.devicesFacadeService.fetchDeviceSettings();
        }
      });
  }

  loadSettingsByRole(firstRoleId: number) {
    this.devicesSettingsFacadeService
      .getDevicesSettingsByRole(firstRoleId)
      .pipe(take(1))
      .subscribe((settings) => {
        this.settingsData = settings;
        this.formGroup.patchValue(settings, { emitEvent: false });
      });
  }

  private initRole(roles: TOption<number>[]) {
    const firstRoleId = roles[0].value;
    this.formGroup.patchValue({ roleId: firstRoleId }, { emitEvent: false });
    this.loadSettingsByRole(firstRoleId);
  }
}
