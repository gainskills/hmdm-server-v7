import { inject, Injectable } from '@angular/core';
import { PushRetentionSettings, SettingsService } from './settings.service';

@Injectable()
export class SettingsFacadeService {
  private readonly settingsService: SettingsService = inject(SettingsService);

  fetchSettings() { return this.settingsService.fetchSettings(); }

  saveSettings(settings: PushRetentionSettings) { return this.settingsService.saveSettings(settings); }

  purgeMessages(days: number) {
    return this.settingsService.purgeMessages(days);
  }
}
