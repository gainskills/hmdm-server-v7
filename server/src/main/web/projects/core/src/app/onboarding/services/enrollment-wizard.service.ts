import { HttpContext } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { SKIP_ALERT } from 'hmdm-ui-kit';
import { catchError, EMPTY, expand, forkJoin, map, Observable, of, reduce, switchMap, tap } from 'rxjs';
import { ApplicationDialogService } from '../../applications/services/application-dialog.service';
import { TApplicationFormEmitValue } from '../../applications/types/application-form.type';
import { APP_ACTION } from '../../configurations/const/app-action.const';
import { EApplicationArchitecture } from '../../entity/application/enum/application-architecture.enum';
import { EApplicationType } from '../../entity/application/enum/application-type.enum';
import { ApplicationService } from '../../entity/application/services/application.service';
import { TApplicationDTO } from '../../entity/application/types/application-dto.type';
import { TFileUploadResult } from '../../entity/application/types/file-upload-result.type';
import { TDevice } from '../../devices/types/device.type';
import { ConfigurationService } from '../../entity/configuration/services/configuration.service';
import { TAppSettingsDTO } from '../../entity/configuration/types/app-settings-dto.type';
import { TConfigurationDTO } from '../../entity/configuration/types/configuration-dto.type';
import { DevicesService } from '../../entity/device/services/devices.service';
import { ConfigurationService as SharedConfigurationService } from '../../shared/services/configuration.service';
import { KIOSK_BROWSER_PKG, KIOSK_BROWSER_START_URL } from '../const/onboarding.const';

export type TWizardScenario = 'kiosk' | 'launcher' | 'default';
export type TWizardKioskType = 'native' | 'web';

export type TWizardConfiguration = {
  configuration: TConfigurationDTO;
  // All customer apps, with their action in this configuration (BLOCK = not linked)
  applications: TApplicationDTO[];
};

// The app the kiosk runs: the configuration refers to it by version id
export type TKioskApp = {
  applicationId: number;
  versionId: number;
};

// The device to enroll first
export type TWizardDevice = {
  id: number;
  number: string;
};

// Server calls of the enrollment wizard
@Injectable({ providedIn: 'root' })
export class EnrollmentWizardService {
  private readonly configurationService = inject(ConfigurationService);
  private readonly sharedConfigurationService = inject(SharedConfigurationService);
  private readonly applicationService = inject(ApplicationService);
  private readonly applicationDialogService = inject(ApplicationDialogService);
  private readonly devicesService = inject(DevicesService);

  loadConfiguration(configurationId: number): Observable<TWizardConfiguration> {
    return forkJoin({
      configuration: this.configurationService.getConfigurationsById(configurationId),
      applications: this.configurationService.getConfigurationApps(configurationId),
    });
  }

  // Creates the app from an uploaded APK, or a new version of an app with the same package.
  // null: cancelled by the user (duplicate package dialog) or failed
  saveApkApp(upload: TFileUploadResult): Observable<TKioskApp | null> {
    const details = upload.fileDetails;
    if (!details) {
      return of(null);
    }

    const existing: TApplicationDTO | null = upload.application;

    // This version is already uploaded: just use it
    if (upload.exists && existing) {
      return this.applicationService.getVersionsByApplicationId(existing.id).pipe(
        map((versions) => {
          const version = versions.find((v) => v.version === details.version);
          return version ? { applicationId: existing.id, versionId: version.id } : null;
        }),
        catchError(() => of(null)),
      );
    }

    const data = {
      type: EApplicationType.APP,
      name: existing?.name || details.name,
      pkg: details.pkg,
      version: details.version,
      versionCode: details.versionCode,
      arch: details.arch ?? EApplicationArchitecture.NONE,
      runAfterInstall: !!existing?.runAfterInstall,
      runAtBoot: !!existing?.runAtBoot,
      system: false,
      url: '',
      file: null,
      filePath: upload.serverPath,
      versionExists: false,
      showIcon: true,
      iconId: null,
      iconText: null,
    } as TApplicationFormEmitValue;

    return this.saveApp(data);
  }

  // Web kiosk: the customer's Kiosk Browser app (null if there is none), preferring the entry
  // already installed by the configuration
  findKioskBrowser(applications: TApplicationDTO[]): TApplicationDTO | null {
    const browsers = applications.filter((app) => app.pkg === KIOSK_BROWSER_PKG);
    return browsers.find((a) => a.action === APP_ACTION.ALLOW) ?? browsers[0] ?? null;
  }

  // Sets the page the Kiosk Browser opens: updates its start_url setting or adds one
  setKioskBrowserUrl(
    settings: TAppSettingsDTO[],
    browser: TApplicationDTO,
    url: string,
  ): TAppSettingsDTO[] {
    const isStartUrl = (s: TAppSettingsDTO) =>
      s.applicationPkg === KIOSK_BROWSER_PKG && s.name === KIOSK_BROWSER_START_URL;
    const lastUpdate = Date.now();

    // Not changed: the same array tells that there is nothing to save
    const current = settings.filter(isStartUrl);
    if (current.length && current.every((s) => s.value === url)) {
      return settings;
    }

    if (current.length) {
      return settings.map((s) => (isStartUrl(s) ? { ...s, value: url, lastUpdate } : s));
    }

    return [
      ...settings,
      {
        applicationId: browser.id,
        applicationName: browser.name,
        applicationPkg: KIOSK_BROWSER_PKG,
        name: KIOSK_BROWSER_START_URL,
        type: 'STRING',
        value: url,
        readonly: false,
        variable: false,
        lastUpdate,
      },
    ];
  }

  // Reloads the configuration's apps: an app created in the wizard isn't in the list loaded before
  getConfigurationApps(configurationId: number): Observable<TApplicationDTO[]> {
    return this.configurationService.getConfigurationApps(configurationId);
  }

  // Saves the configuration with the apps linked to it; null if it failed
  saveConfiguration(
    configuration: TConfigurationDTO,
    applications: TApplicationDTO[],
  ): Observable<TConfigurationDTO | null> {
    // Same as the configuration editor: apps not installed ("block") aren't linked
    const linked = applications.filter((app) => app.action !== APP_ACTION.BLOCK);

    return this.configurationService
      .updateConfiguration({ ...configuration, applications: linked })
      .pipe(
        tap((saved) => {
          // Refresh the configuration list used elsewhere in the app
          if (saved) {
            this.sharedConfigurationService.fetchAll();
          }
        }),
      );
  }

  private devicePages(configurationId?: number, enrollmentDateFrom?: string) {
    const pageSize = 100;
    const context = enrollmentDateFrom ? new HttpContext().set(SKIP_ALERT, true) : undefined;
    const load = (pageNum: number) => this.devicesService.getAllDevices({
      pageNum, pageSize, sortBy: null, sortDir: 'asc', configurationId, enrollmentDateFrom,
    }, context);
    return load(1).pipe(
      expand(({ data }, index) => (index + 1) * pageSize < data.totalItemsCount ? load(index + 2) : EMPTY),
      map(({ data }) => data.items as TDevice[]),
    );
  }

  // Number of the enrolled devices using the configuration: a change of it applies to them immediately
  countEnrolledDevices(configurationId: number): Observable<number> {
    // dateFrom is inclusive; devices with no report have a null or zero lastUpdate.
    return this.devicesService.getAllDevices({
      pageNum: 1, pageSize: 1, sortBy: null, sortDir: 'asc', configurationId, dateFrom: new Date(1).toISOString(),
    }).pipe(map(({ data }) => data.totalItemsCount));
  }

  // Devices with this configuration enrolled since yesterday: the margin covers a difference between
  // the server's and the browser's clocks. Polled, so errors aren't shown
  getRecentlyEnrolledDevices(configurationId: number): Observable<TDevice[]> {
    const since = new Date(Date.now() - 24 * 60 * 60 * 1000).toISOString();
    return this.devicePages(configurationId, since).pipe(
      reduce((devices, page) => { devices.push(...page); return devices; }, [] as TDevice[]),
    );
  }

  // Free number for a new device; empty if it can't be generated: the user may type it
  generateDeviceNumber(): Observable<string> {
    return this.devicesService.getFreeDeviceNumber().pipe(
      map((response) => response.data ?? ''),
      catchError(() => of('')),
    );
  }

  // The number is used by an enrolled device, or by a device the user has no access to.
  // A device which has never connected isn't a duplicate: it is waiting for the enrollment
  isDeviceNumberUsed(number: string): Observable<boolean> {
    // "Not found" is a good result here, not an error to show
    return this.devicesService
      .getDeviceByNumber(number, new HttpContext().set(SKIP_ALERT, true))
      .pipe(
        map((response) =>
          response.status === 'OK'
            ? !!response.data?.lastUpdate
            : response.message === 'error.duplicate.device',
        ),
      );
  }

  // Assigns the configuration to the devices not enrolled yet. The enrolled ones are in use and keep their
  // configuration.
  // Returns the first device (null if there are none); fails if the server rejects the change
  assignToDevices(configurationId: number): Observable<TWizardDevice | null> {
    return this.devicePages()
      .pipe(
        reduce((pending, page) => {
          for (const device of page) {
            if (!device.lastUpdate && device.id != null) pending.set(device.id, { id: device.id, number: device.number });
          }
          return pending;
        }, new Map<number, TWizardDevice>()),
        switchMap((pending) => {
          if (!pending.size) {
            return of(null);
          }

          return this.devicesService
            .configurationBulk({ ids: [...pending.keys()].sort((a, b) => a - b), configurationId }, true)
            .pipe(
              map((result) => {
                if (result.status !== 'OK') {
                  throw new Error(result.message ?? 'error.internal.server');
                }
                return result.data == null ? null : pending.get(result.data) ?? null;
              }),
            );
        }),
      );
  }

  private saveApp(data: TApplicationFormEmitValue): Observable<TKioskApp | null> {
    return this.applicationDialogService.resolveAndSave(data, true).pipe(
      map((result) => {
        if (result.outcome !== 'saved' || !result.entity) {
          return null;
        }

        const entity = result.entity;
        // A new version of an existing app, or a new app with its first version
        return 'applicationId' in entity
          ? { applicationId: entity.applicationId, versionId: entity.id }
          : { applicationId: entity.id, versionId: entity.usedVersionId ?? entity.latestVersion };
      }),
      catchError(() => of(null)),
    );
  }
}
