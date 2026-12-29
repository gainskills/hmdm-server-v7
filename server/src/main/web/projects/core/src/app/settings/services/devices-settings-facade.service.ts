import { inject, Injectable } from '@angular/core';
import { Observable, tap } from 'rxjs';
import { SettingsService } from '../../entity/settings/services/settings.service';
import { TDevicesSettingsDTO } from '../../entity/settings/types/devices-settings-dto.type';
import { SnackBarService } from 'hmdm-ui-kit';

@Injectable({
  providedIn: 'root',
})
export class DevicesSettingsFacadeService {
  private readonly settingsService = inject(SettingsService);
  private readonly snackbarService = inject(SnackBarService);

  getDevicesSettingsByRole(roleId: number) {
    return this.settingsService.getDevicesSettingsByRole(roleId);
  }

  updateDevicesSettings(settings: TDevicesSettingsDTO): Observable<boolean> {
    return this.settingsService.updateDevicesSettings(settings).pipe(
      tap((ok) => {
        if (ok) {
          this.snackbarService.success('success.settings.common.saved');
        }
      }),
    );
  }
}
