import { computed, effect, inject, Injectable, linkedSignal, Signal, signal, WritableSignal } from '@angular/core';
import { finalize, Subscription, take } from 'rxjs';
import { ConfigurationService } from '../../entity/configuration/services/configuration.service';
import { TAppSettingsDTO } from '../../entity/configuration/types/app-settings-dto.type';
import { TConfigurationDTO } from '../../entity/configuration/types/configuration-dto.type';
import { TConfigurationFileDTO } from '../../entity/configuration/types/configuration-file-dto.type';
import { TConfigurationCommonFormValue } from '../types/configuration-common-form.type';
import { TConfigurationDesignFormValue } from '../types/configuration-design-form.type';
import { TConfigurationMDMFormValue } from '../types/configuration-mdm-form.type';
import { ConfigurationService as SharedConfigurationService } from '../../shared/services/configuration.service';
import { UserStateService } from '../../shared/services/user-state.service';
import { SnackBarService } from 'hmdm-ui-kit';

@Injectable({
  providedIn: 'root',
})
export class ConfigurationDetailsFacadeService {
  private readonly configurationService = inject(ConfigurationService);
  private readonly sharedConfigurationService = inject(SharedConfigurationService);
  private readonly snackBarService = inject(SnackBarService);
  private readonly session = inject(UserStateService).session;
  private loadRequest?: Subscription;
  private readonly _editor = linkedSignal({ source: this.session, computation: () => Symbol() });
  readonly editor = this._editor.asReadonly();
  private readonly _detailsReady = linkedSignal({ source: this.editor, computation: () => false });
  readonly detailsReady = this._detailsReady.asReadonly();
  readonly loadFailed = linkedSignal({ source: this.editor, computation: () => false });
  readonly isSaving = linkedSignal({ source: this.editor, computation: () => false });
  private editRevision = 0;
  private readonly _configurationId = linkedSignal({
    source: this.session,
    computation: (): number | null => null,
  });
  private readonly _currentConfiguration = linkedSignal({
    source: this.session,
    computation: (): TConfigurationDTO | null => null,
  });
  private readonly _reloadTrigger: WritableSignal<number> = signal(0);
  private readonly _hasUnsavedChanges = linkedSignal({
    source: this.session,
    computation: () => false,
  });

  private configurationCommonValue: TConfigurationCommonFormValue | null = null;
  private configurationDesignValue: TConfigurationDesignFormValue | null = null;
  private configurationMDMValue: TConfigurationMDMFormValue | null = null;

  constructor() {
    let previousSession = this.session();
    effect(() => {
      const session = this.session();
      if (session === previousSession) return;
      previousSession = session;
      this.loadRequest?.unsubscribe();
      this.configurationCommonValue = null;
      this.configurationDesignValue = null;
      this.configurationMDMValue = null;
    });
  }

  currentConfiguration = this._currentConfiguration.asReadonly();
  configurationId = this._configurationId.asReadonly();
  reloadTrigger = this._reloadTrigger.asReadonly();
  hasUnsavedChanges = this._hasUnsavedChanges.asReadonly();
  appSettings: Signal<TAppSettingsDTO[]> = computed(() => {
    const config = this._currentConfiguration();

    if (config) {
      return config.applicationSettings || [];
    }

    return [];
  });

  configurationFiles: Signal<TConfigurationFileDTO[]> = computed(() => {
    const config = this._currentConfiguration();

    if (config) {
      return config.files || [];
    }

    return [];
  });

  markUnsavedChanges(): void {
    this.editRevision++;
    this._hasUnsavedChanges.set(true);
  }

  setCurrentConfigurationId(id: number | null): void {
    this._editor.set(Symbol());
    this.editRevision = 0;
    this._currentConfiguration.set(null);
    this._hasUnsavedChanges.set(false);
    // This service lives for the whole session: drop the tab values kept from the configuration
    // edited before, otherwise saving this one would copy them onto it
    this.configurationCommonValue = null;
    this.configurationDesignValue = null;
    this.configurationMDMValue = null;
    this._configurationId.set(id);
    this._reloadTrigger.update((v) => v + 1);

    this.loadRequest?.unsubscribe();
    if (id) {
      const editor = this.editor();
      this.loadRequest = this.configurationService
        .getConfigurationsById(id)
        .pipe(take(1))
        .subscribe({
          next: (config) => {
            if (editor === this.editor()) {
              this._currentConfiguration.set(config);
              this._detailsReady.set(true);
            }
          },
          error: () => { if (editor === this.editor()) this.loadFailed.set(true); },
        });
    } else {
      this._currentConfiguration.set(null);
      this._detailsReady.set(true);
    }
  }

  setConfigurationCommon(formValue: TConfigurationCommonFormValue): void {
    this.markUnsavedChanges();

    this.configurationCommonValue = formValue;

    this._currentConfiguration.update((config) => {
      if (!config) {
        return config;
      }

      return {
        ...config,
        ...formValue,
      };
    });
  }

  setConfigurationDesign(formValue: TConfigurationDesignFormValue): void {
    this.markUnsavedChanges();

    this.configurationDesignValue = formValue;

    this._currentConfiguration.update((config) => (config ? { ...config, ...formValue } : config));
  }

  setMDMSettings(formValue: TConfigurationMDMFormValue): void {
    this.markUnsavedChanges();

    this.configurationMDMValue = formValue;

    this._currentConfiguration.update((config) => (config ? { ...config, ...formValue } : config));
  }

  // The main or content app switched to another version in the app list: the configuration
  // refers to those apps by version id
  setMDMAppVersionIds(
    versionIds: Partial<Pick<TConfigurationMDMFormValue, 'mainAppId' | 'contentAppId'>>,
  ): void {
    this.markUnsavedChanges();

    if (this.configurationMDMValue) {
      this.configurationMDMValue = { ...this.configurationMDMValue, ...versionIds };
    }

    this._currentConfiguration.update((config) => (config ? { ...config, ...versionIds } : config));
  }

  addAppSetting(appSetting: TAppSettingsDTO): void {
    this.markUnsavedChanges();

    this._currentConfiguration.update((config) => {
      if (!config) {
        return config;
      }

      const settings = [...(config.applicationSettings || []), appSetting];

      return {
        ...config,
        ...this.configurationCommonValue,
        ...this.configurationDesignValue,
        ...this.configurationMDMValue,
        applicationSettings: settings,
      };
    });
  }

  updateAppSetting(original: TAppSettingsDTO, appSetting: TAppSettingsDTO): void {
    this.markUnsavedChanges();

    this._currentConfiguration.update((config) => {
      if (!config) {
        return config;
      }

      const settings = [...(config.applicationSettings || [])];
      const index = settings.findIndex(
        (setting) => setting === original || (!!original.id && setting.id === original.id),
      );

      if (index !== -1) {
        settings[index] = appSetting;
      }

      return {
        ...config,
        ...this.configurationCommonValue,
        ...this.configurationDesignValue,
        ...this.configurationMDMValue,
        applicationSettings: settings,
      };
    });
  }

  deleteAppSetting(target: TAppSettingsDTO): void {
    this.markUnsavedChanges();

    this._currentConfiguration.update((config) => {
      if (!config) {
        return config;
      }

      const settings = config.applicationSettings || [];
      const updatedSettings = settings.filter(
        (s) => s !== target && (!target.id || s.id !== target.id),
      );

      return {
        ...config,
        ...this.configurationCommonValue,
        ...this.configurationDesignValue,
        ...this.configurationMDMValue,
        applicationSettings: updatedSettings,
      };
    });
  }

  addFile(file: TConfigurationFileDTO): void {
    this.markUnsavedChanges();

    this._currentConfiguration.update((config) => {
      if (!config) {
        return config;
      }

      const files = [...(config.files || []), file];

      return {
        ...config,
        ...this.configurationCommonValue,
        ...this.configurationDesignValue,
        ...this.configurationMDMValue,
        files,
      };
    });
  }

  deleteFile(fileId: number): void {
    this.markUnsavedChanges();

    this._currentConfiguration.update((config) => {
      if (!config) {
        return config;
      }

      const files = config.files || [];
      const updatedFiles = files.filter((f) => f.id !== fileId);

      return {
        ...config,
        ...this.configurationCommonValue,
        ...this.configurationDesignValue,
        ...this.configurationMDMValue,
        files: updatedFiles,
      };
    });
  }

  getUpdatedConfiguration(): TConfigurationDTO | null {
    const currentConfig = this._currentConfiguration();

    if (!currentConfig) {
      return null;
    }

    const merged = {
      ...currentConfig,
      ...this.configurationCommonValue,
      ...this.configurationDesignValue,
      ...this.configurationMDMValue,
    };

    if (merged.passwordMode === 'any') {
      merged.passwordMode = null as any;
    }

    return merged;
  }

  getNewConfiguration(): any {
    if (!this.configurationCommonValue) {
      return null;
    }

    const newApp = {
      ...this.configurationCommonValue,
      ...this.configurationDesignValue,
      ...this.configurationMDMValue,
      eventReceivingComponent: 'com.hmdm.launcher.AdminReceiver',
      defaultFilePath: '/',
      type: 0,
      applicationSettings: [],
      files: [],
    };

    if (newApp.passwordMode === 'any') {
      newApp.passwordMode = '' as any;
    }

    // Remove empty string values from newApp
    Object.keys(newApp).forEach((key) => {
      if (
        newApp[key as keyof typeof newApp] === '' ||
        newApp[key as keyof typeof newApp] === null
      ) {
        delete newApp[key as keyof typeof newApp];
      }
    });

    return newApp;
  }

  // Checks the configuration before it is saved; shows an error and returns false if it's inconsistent
  checkConfigConsistency(config: TConfigurationDTO): boolean {
    // Kiosk mode needs a content app (MDM settings)
    if (config.kioskMode && !config.contentAppId) {
      this.snackBarService.error('error.empty.configuration.contentApp');
      return false;
    }

    return true;
  }

  saveConfiguration(configuration: TConfigurationDTO): void {
    if (!this.detailsReady() || this.isSaving()) return;
    const editor = this.editor();
    const revision = this.editRevision;
    this.isSaving.set(true);
    this.configurationService
      .updateConfiguration(configuration)
      .pipe(take(1), finalize(() => { if (editor === this.editor()) this.isSaving.set(false); }))
      .subscribe({ next: (saved) => {
        if (!saved || editor !== this.editor()) {
          return;
        }

        this.sharedConfigurationService.fetchAll();

        this._configurationId.set(saved.id ?? null);
        if (revision !== this.editRevision) {
          // A successful creation still assigned an ID. Keep it without reverting
          // form changes made while the save was pending.
          this._currentConfiguration.set({
            ...saved,
            ...this._currentConfiguration(),
            ...this.configurationCommonValue,
            ...this.configurationDesignValue,
            ...this.configurationMDMValue,
            id: saved.id,
          });
          return;
        }
        this._currentConfiguration.set(saved);
        this._hasUnsavedChanges.set(false);
      }, error: () => {} });
  }

  updateFile(file: TConfigurationFileDTO): void {
    this.markUnsavedChanges();

    this._currentConfiguration.update((config) => {
      if (!config) {
        return config;
      }

      const files = [...(config.files || []).map((f) => (f.id === file.id ? file : f))];

      return {
        ...config,
        ...this.configurationCommonValue,
        ...this.configurationDesignValue,
        ...this.configurationMDMValue,
        files,
      };
    });
  }

  removeFileChange(id: number, value: boolean): void {
    this.markUnsavedChanges();

    this._currentConfiguration.update((config) => {
      if (!config) {
        return config;
      }

      const files = config.files || [];
      const updatedFiles = files.map((file) => {
        if (file.id === id) {
          return {
            ...file,
            remove: value,
          };
        }
        return file;
      });

      return {
        ...config,
        ...this.configurationCommonValue,
        ...this.configurationDesignValue,
        ...this.configurationMDMValue,
        files: updatedFiles,
      };
    });
  }
}
