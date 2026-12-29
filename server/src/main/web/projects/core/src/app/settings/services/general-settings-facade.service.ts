import { inject, Injectable } from '@angular/core';
import { filter, switchMap, take, tap } from 'rxjs';
import { SettingsService } from '../../entity/settings/services/settings.service';
import { SettingsFacadeService } from '../../shared/services/settings-facade.service';
import { SnackBarService } from 'hmdm-ui-kit';
import { TGeneralSettingsFormValue } from '../types/general-settings-form.type';

@Injectable({
  providedIn: 'root',
})
export class GeneralSettingsFacadeService {
  private readonly settingsService = inject(SettingsService);
  private readonly settingsFacadeService = inject(SettingsFacadeService);
  private readonly snackBarService = inject(SnackBarService);

  updateSettings(settings: TGeneralSettingsFormValue): void {
    this.settingsService
      .updateSettings({
        ...this.settingsFacadeService.settings()!,
        ...settings,
      })
      .pipe(
        filter((ok) => ok),
        tap(() => this.snackBarService.success('success.settings.saved')),
        switchMap(() => this.settingsFacadeService.fetchSettings()),
        take(1),
      )
      .subscribe();
  }
}
