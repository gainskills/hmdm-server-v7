import { Component, computed, inject, signal, WritableSignal } from '@angular/core';
import { toObservable, toSignal } from '@angular/core/rxjs-interop';
import {
  FormControl,
  FormGroup,
  ReactiveFormsModule,
  StatusChangeEvent,
  ValidationErrors,
  Validators,
} from '@angular/forms';
import { MatRadioModule } from '@angular/material/radio';
import { Router } from '@angular/router';
import { TranslateService } from '@ngx-translate/core';
import {
  ConfirmDialog,
  DialogBase,
  FileInputComponent,
  LoaderDirective,
  MAT_DIALOG_DATA,
  MatButtonModule,
  MatIconModule,
  patternMessageValidator,
  TextAreaInputComponent,
  TextInputComponent,
  TranslatePipe,
} from 'hmdm-ui-kit';
import {
  catchError,
  EMPTY,
  exhaustMap,
  filter,
  finalize,
  map,
  Observable,
  of,
  Subject,
  switchMap,
  take,
  takeUntil,
  tap,
  timer,
} from 'rxjs';
import { APP_ACTION } from '../../../configurations/const/app-action.const';
import { DevicesFacadeService } from '../../../devices/services/devices-facade.service';
import { TDevice } from '../../../devices/types/device.type';
import { ApplicationService } from '../../../entity/application/services/application.service';
import { TApplicationCategory } from '../../../entity/application/types/application-category.type';
import { TApplicationDTO } from '../../../entity/application/types/application-dto.type';
import { TFileUploadResult } from '../../../entity/application/types/file-upload-result.type';
import { TConfigurationDTO } from '../../../entity/configuration/types/configuration-dto.type';
import { UploadStatusComponent } from '../../../shared/components/upload-status/upload-status';
import { REGEX } from '../../../shared/const/regex.const';
import { QrFacadeService } from '../../../shared/services/qr-facade.service';
import { SnackBarService } from '../../../shared/services/snack-bar.service';
import { TUploadStatus } from '../../../shared/types/upload-status.type';
import { trackUploadProgress } from '../../../shared/utils/track-upload-progress';
import {
  buildHelpMessage,
  ONBOARDING_CONTACT_URL,
  PREMIUM_REQUEST_MESSAGE,
} from '../../const/onboarding.const';
import {
  EnrollmentWizardService,
  TKioskApp,
  TWizardConfiguration,
  TWizardKioskType,
  TWizardScenario,
} from '../../services/enrollment-wizard.service';
import { OnboardingService } from '../../services/onboarding.service';
import { TOnboardingState, TWizardOption } from '../../types/onboarding-state.type';
import { DeviceSetupAnimation } from '../device-setup-animation/device-setup-animation';
import { DeviceEnrolledDialog } from '../device-enrolled-dialog/device-enrolled-dialog';
import {
  OnboardingSkipDialog,
  TOnboardingSkipResult,
} from '../onboarding-skip-dialog/onboarding-skip-dialog';
import { ScenarioPicture } from '../scenario-picture/scenario-picture';
import { WelcomePicture } from '../welcome-picture/welcome-picture';

type TWizardStep =
  | 'intro'
  | 'scenario'
  | 'premium'
  | 'kiosk'
  | 'launcher'
  // After the configuration is applied
  | 'reset'
  | 'help'
  | 'qr';

// Titles of the steps, shown as the dialog title
const STEP_TITLES: Record<TWizardStep, string> = {
  intro: 'wizard.intro.title',
  scenario: 'wizard.scenario.title',
  premium: 'wizard.premium.title',
  kiosk: 'wizard.kiosk.title',
  launcher: 'wizard.launcher.title',
  reset: 'wizard.welcome.title',
  help: 'wizard.help.title',
  qr: 'wizard.qr.title',
};

// How often the QR code step checks if the device is enrolled
const ENROLLMENT_CHECK_INTERVAL = 5000;

// A row of the launcher desktop lists: all apps of a category, or a single app without a category
type TLauncherItem = {
  // Translated name of the category, or the app name
  name: string;
  isCategory: boolean;
  apps: TApplicationDTO[];
};

// Categories look like the other apps: one alphabetical list
const compareLauncherItems = (a: TLauncherItem, b: TLauncherItem): number => a.name.localeCompare(b.name);

// Opened at login of a user having no devices: sets up a configuration and guides through enrolling the first device (#30373)
@Component({
  selector: 'core-enrollment-wizard',
  templateUrl: './enrollment-wizard.html',
  styleUrl: './enrollment-wizard.scss',
  imports: [
    ReactiveFormsModule,
    TranslatePipe,
    MatButtonModule,
    MatIconModule,
    MatRadioModule,
    LoaderDirective,
    TextInputComponent,
    TextAreaInputComponent,
    FileInputComponent,
    UploadStatusComponent,
    ScenarioPicture,
    WelcomePicture,
    DeviceSetupAnimation,
  ],
})
export class EnrollmentWizard extends DialogBase {
  private readonly router = inject(Router);
  private readonly onboardingService = inject(OnboardingService);
  private readonly wizardService = inject(EnrollmentWizardService);
  private readonly applicationService = inject(ApplicationService);
  private readonly qrFacadeService = inject(QrFacadeService);
  private readonly devicesFacadeService = inject(DevicesFacadeService);
  private readonly snackBarService = inject(SnackBarService);
  private readonly translateService = inject(TranslateService);

  private readonly state = inject<TOnboardingState>(MAT_DIALOG_DATA);
  // Community edition: the kiosk mode leads to the Premium offer
  readonly isCommunity = this.state.community;

  private readonly allScenarios: { value: TWizardScenario; title: string; description: string }[] = [
    { value: 'launcher', title: 'wizard.scenario.launcher', description: 'wizard.scenario.launcher.description' },
    { value: 'kiosk', title: 'wizard.scenario.kiosk', description: 'wizard.scenario.kiosk.description' },
    { value: 'default', title: 'wizard.scenario.default', description: 'wizard.scenario.default.description' },
  ];
  private readonly allKioskTypes: { value: TWizardKioskType; viewValue: string }[] = [
    { value: 'native', viewValue: 'wizard.kiosk.type.native' },
    { value: 'web', viewValue: 'wizard.kiosk.type.web' },
  ];
  // Kiosk types having a configuration
  readonly kioskTypeOptions = this.allKioskTypes.filter(
    ({ value }) => this.state.configurations[`kiosk_${value}`],
  );
  // Scenarios having a configuration. Community edition: the kiosk mode can't be set up
  private readonly configuredScenarios = this.allScenarios.filter(({ value }) =>
    value === 'kiosk'
      ? !this.isCommunity && this.kioskTypeOptions.length > 0
      : this.state.configurations[value],
  );
  readonly isNothingAvailable = !this.configuredScenarios.length;
  // Community edition: the kiosk mode is offered anyway, it leads to the Premium offer
  readonly scenarios = this.allScenarios.filter(
    (scenario) =>
      this.configuredScenarios.includes(scenario) || (scenario.value === 'kiosk' && this.isCommunity),
  );

  // Visited steps: Back returns to the previous one
  private readonly history: WritableSignal<TWizardStep[]> = signal(['intro']);
  readonly step = computed(() => this.history()[this.history().length - 1]);
  readonly title = computed(() => STEP_TITLES[this.step()]);
  readonly isBusy = signal(false);
  // The configuration is saved and assigned: the wizard can be closed without a confirmation
  readonly isApplied = signal(false);

  // The only scenario available is pre-selected
  readonly scenario = new FormControl<TWizardScenario | null>(
    this.configuredScenarios.length === 1 ? this.configuredScenarios[0].value : null,
    Validators.required,
  );
  readonly kioskForm = new FormGroup({
    type: new FormControl<TWizardKioskType>(this.kioskTypeOptions[0]?.value ?? 'native', { nonNullable: true }),
    file: new FormControl<File | null>(null),
    url: new FormControl('', {
      nonNullable: true,
      validators: [Validators.required, patternMessageValidator(REGEX.filePath, 'filePath')],
    }),
  });

  // Message for the contact form (help or Premium request)
  readonly message = new FormControl('', { nonNullable: true });

  // Signals of the form values, for the template's computed state
  readonly scenarioValue = toSignal(this.scenario.valueChanges, { initialValue: this.scenario.value });
  readonly kioskType = toSignal(this.kioskForm.controls.type.valueChanges, {
    initialValue: this.kioskForm.controls.type.value,
  });
  private readonly urlStatus = toSignal(this.kioskForm.controls.url.statusChanges, {
    initialValue: this.kioskForm.controls.url.status,
  });

  // APK upload of the native kiosk app
  readonly uploadStatus: WritableSignal<TUploadStatus> = signal('idle');
  readonly uploadProgress: WritableSignal<number | null> = signal(null);
  private readonly uploadResult: WritableSignal<TFileUploadResult | null> = signal(null);
  private readonly uploadAbort$ = new Subject<void>();
  // The app created from the uploaded APK
  private uploadedApp: TKioskApp | null = null;

  readonly isKioskValid = computed(() =>
    this.kioskType() === 'native'
      ? this.uploadStatus() === 'success' && !!this.uploadResult()?.fileDetails
      : this.urlStatus() === 'VALID',
  );

  // Configuration being edited: the one of the chosen wizard option
  private loaded: TWizardConfiguration | null = null;

  // Managed launcher: apps of the configuration grouped by category, split by "show on desktop"
  readonly availableItems: WritableSignal<TLauncherItem[]> = signal([]);
  readonly desktopItems: WritableSignal<TLauncherItem[]> = signal([]);
  readonly selectedItems: WritableSignal<TLauncherItem[]> = signal([]);
  // true - the app is on the desktop, false - removed by the user (its category is moved off
  // the desktop), missing - not on the desktop and not removed
  private readonly appChecks: WritableSignal<Map<TApplicationDTO, boolean>> = signal(new Map());
  // Apps as currently saved in the configuration, in the order of the loaded ones
  private sourceApplications: TApplicationDTO[] = [];

  // Enrollment of the first device: its number, or a generated one if all devices are already enrolled.
  // The user may change it; if the number is cleared, the device asks for it
  private savedConfiguration: TConfigurationDTO | null = null;
  readonly deviceNumber = new FormControl('', {
    nonNullable: true,
    validators: patternMessageValidator(REGEX.deviceNumber, 'deviceNumber'),
    asyncValidators: (control) => this.checkDuplicateNumber(control.value),
  });
  // Showing the field restarts the running check silently: its result is reported by events only,
  // not by statusChanges
  private readonly deviceNumberStatus$ = this.deviceNumber.events.pipe(
    filter((event) => event instanceof StatusChangeEvent),
    map((event) => event.status),
  );
  readonly deviceNumberStatus = toSignal(this.deviceNumberStatus$, {
    initialValue: this.deviceNumber.status,
  });
  readonly qrCodeUrl = signal('');
  // Devices enrolled before the QR code is shown; null until they are loaded
  private enrolledIds: Set<number> | null = null;

  constructor() {
    super();
    this.kioskForm.controls.file.valueChanges
      .pipe(this.untilDestroyed())
      .subscribe((file) => this.uploadApk(file));
    // Native and web kiosks have different configurations: load it again
    this.kioskForm.controls.type.valueChanges
      .pipe(this.untilDestroyed())
      .subscribe(() => (this.loaded = null));
    // The QR code is built after the number is checked
    this.deviceNumberStatus$
      .pipe(
        this.untilDestroyed(),
        filter((status) => status === 'VALID'),
      )
      .subscribe(() => this.updateQrCode());
    // While the QR code is shown, wait for the device
    toObservable(this.step)
      .pipe(
        switchMap((step) => (step === 'qr' ? this.waitForDevice() : EMPTY)),
        take(1),
        // Must be the last: otherwise a closed wizard keeps waiting
        this.untilDestroyed(),
      )
      .subscribe((device) => this.onDeviceEnrolled(device));
  }

  goTo(step: TWizardStep): void {
    this.history.update((steps) => [...steps, step]);
  }

  onBack(): void {
    this.history.update((steps) => (steps.length > 1 ? steps.slice(0, -1) : steps));
    // These steps may change the scenario or the kiosk type, and with them the configuration.
    // The launcher step needs the loaded one to save the desktop again
    if (['scenario', 'kiosk'].includes(this.step())) {
      this.loaded = null;
    }
  }

  // Scenario chosen: kiosk settings come first (the kiosk type decides the configuration);
  // other scenarios open their configuration right away
  onScenarioNext(): void {
    const scenario = this.scenario.value;
    this.loaded = null;

    if (scenario === 'kiosk' && this.isCommunity) {
      this.message.setValue(PREMIUM_REQUEST_MESSAGE);
      this.goTo('premium');
    } else if (scenario === 'kiosk') {
      this.goTo('kiosk');
    } else if (scenario) {
      this.openConfiguration(scenario);
    }
  }

  // The QR code installer doesn't start on the device
  onInstallerNotSeen(): void {
    this.message.setValue(buildHelpMessage(this.scenario.value, this.kioskType()));
    this.goTo('help');
  }

  // Opens the contact form with the message filled in
  onContact(): void {
    window.open(
      `${ONBOARDING_CONTACT_URL}?q=${encodeURIComponent(this.message.value)}`,
      '_blank',
      'noopener',
    );
  }

  onShowQrCode(): void {
    // Check the number again (it may have been used since then) and build the QR code
    this.deviceNumber.updateValueAndValidity();
    this.goTo('qr');
  }

  // Runs on each change of the number; the previous check is cancelled, so the delay works as a debounce
  private checkDuplicateNumber(value: string): Observable<ValidationErrors | null> {
    const number = value.trim();
    if (!number) {
      return of(null);
    }

    return timer(300).pipe(
      switchMap(() => this.wizardService.isDeviceNumberUsed(number)),
      map((isUsed) => (isUsed ? { duplicateDevice: true } : null)),
      // A failed check shouldn't stop the enrollment
      catchError(() => of(null)),
    );
  }

  private updateQrCode(): void {
    const configuration = this.savedConfiguration;
    if (!configuration) {
      return;
    }

    this.qrCodeUrl.set(
      this.qrFacadeService.buildQrCodeUrl({
        qrCodeKey: configuration.qrCodeKey,
        deviceId: encodeURIComponent(this.deviceNumber.value.trim()),
        // A device with a new number is added to the list with this configuration
        params: { ...this.parseQrParameters(configuration.qrParameters), create: true },
      }),
    );
  }

  // Emits the first device enrolled with the saved configuration after the QR code is shown
  private waitForDevice(): Observable<TDevice> {
    return timer(0, ENROLLMENT_CHECK_INTERVAL).pipe(
      // A failed check is skipped: the next one may succeed
      exhaustMap(() =>
        this.wizardService
          .getRecentlyEnrolledDevices(this.savedConfiguration!.id!)
          .pipe(catchError(() => EMPTY)),
      ),
      map((devices) => {
        // The first check only remembers the devices already enrolled
        this.enrolledIds ??= new Set(devices.map((device) => device.id!));
        return devices.find((device) => !this.enrolledIds!.has(device.id!));
      }),
      filter((device) => !!device),
    );
  }

  private onDeviceEnrolled(device: TDevice): void {
    // The devices page is behind the congratulations
    this.onSave();
    this.dialog.open(DeviceEnrolledDialog, { data: device, width: '560px', maxWidth: '95vw' });
  }

  // Finish: open the devices page with the refreshed list, where the device status is seen
  override onSave(): void {
    this.devicesFacadeService.silentUpdateDevices();
    this.dialogRef.close();
    this.router.navigate(['home', 'devices']);
  }

  // Close button and "Skip onboarding"
  override onCancel(): void {
    if (this.isBusy()) {
      return;
    }

    // Nothing to confirm: the configuration is applied
    if (this.isApplied()) {
      this.dialogRef.close();
      return;
    }

    this.dialog
      .open<OnboardingSkipDialog, void, TOnboardingSkipResult>(OnboardingSkipDialog, {
        width: '480px',
      })
      .afterClosed()
      .pipe(take(1), filter(Boolean))
      .subscribe(({ dontOpenAgain }) => {
        if (dontOpenAgain) {
          this.onboardingService.complete().pipe(take(1)).subscribe();
        }
        this.dialogRef.close();
      });
  }

  // Loads the configuration of the wizard option
  private openConfiguration(option: TWizardOption): void {
    this.isBusy.set(true);
    this.wizardService
      .loadConfiguration(this.state.configurations[option]!)
      .pipe(take(1))
      .subscribe({
        next: (loaded) => {
          // Before the next step: it may be busy itself
          this.isBusy.set(false);
          this.useConfiguration(loaded);
        },
        // The response alert interceptor already shows server errors
        error: () => this.isBusy.set(false),
      });
  }

  // Continues the scenario with this configuration
  private useConfiguration(loaded: TWizardConfiguration): void {
    this.loaded = loaded;

    switch (this.scenario.value) {
      case 'kiosk':
        this.onKioskNext();
        break;
      case 'launcher':
        this.openLauncherStep(loaded);
        break;
      case 'default':
        this.finishDefaultLauncher();
        break;
    }
  }

  // Managed launcher desktop: a click selects or deselects a row, several rows may be selected
  onToggleItem(item: TLauncherItem): void {
    this.selectedItems.update((items) =>
      items.includes(item) ? items.filter((i) => i !== item) : [...items, item],
    );
  }

  // Moves the selected rows, or the double-clicked one
  onMoveToDesktop(items: TLauncherItem[] = this.selectedItems()): void {
    this.moveItems(items, this.availableItems, this.desktopItems);
  }

  onMoveToAvailable(items: TLauncherItem[] = this.selectedItems()): void {
    this.moveItems(items, this.desktopItems, this.availableItems);
  }

  onLauncherNext(): void {
    if (!this.loaded) {
      return;
    }

    const checks = this.appChecks();
    const available = new Set(this.availableItems().flatMap((item) => item.apps));
    // Apps on the desktop are allowed, removed ones are taken out of the configuration, and other
    // apps of the available rows lose their icon. The rest doesn't change
    const applications = this.loaded.applications.map((app) => {
      switch (checks.get(app)) {
        case true:
          return { ...app, action: APP_ACTION.ALLOW, showIcon: true };
        case false:
          return { ...app, action: APP_ACTION.BLOCK };
        default:
          return available.has(app) ? { ...app, showIcon: false } : app;
      }
    });

    this.apply(
      { ...this.loaded.configuration, kioskMode: false, runDefaultLauncher: false },
      of(this.sourceApplications),
      () => applications,
    );
  }

  onKioskNext(): void {
    if (!this.isKioskValid()) {
      return;
    }

    const { type, url } = this.kioskForm.getRawValue();

    // The kiosk configuration depends on the kiosk type: load it first
    const loaded = this.loaded;
    if (!loaded) {
      this.openConfiguration(`kiosk_${type}`);
      return;
    }

    // Kiosk settings common to the native and the web app; the kiosk restrictions stay as configured
    const kioskConfiguration = (kioskApp: TKioskApp): TConfigurationDTO => ({
      ...loaded.configuration,
      kioskMode: true,
      runDefaultLauncher: false,
      contentAppId: kioskApp.versionId,
    });

    if (type === 'web') {
      // Web page: the Kiosk Browser app opens the URL set in its start_url setting
      const browser = this.wizardService.findKioskBrowser(loaded.applications);
      if (!browser) {
        this.snackBarService.error('wizard.kiosk.browser.missing');
        return;
      }

      const kioskApp = {
        applicationId: browser.id,
        versionId: browser.usedVersionId ?? browser.latestVersion,
      };
      this.apply(
        {
          ...kioskConfiguration(kioskApp),
          applicationSettings: this.wizardService.setKioskBrowserUrl(
            loaded.configuration.applicationSettings || [],
            browser,
            url,
          ),
        },
        of(loaded.applications),
        (apps) => this.installKioskApp(apps, kioskApp),
      );
      return;
    }

    this.isBusy.set(true);
    // An uploaded file can be saved as an app only once: reuse the app if the previous attempt failed later
    (this.uploadedApp ? of(this.uploadedApp) : this.wizardService.saveApkApp(this.uploadResult()!))
      .pipe(take(1))
      .subscribe((kioskApp) => {
        // Cancelled or failed: stay on this step
        if (!kioskApp) {
          this.isBusy.set(false);
          return;
        }
        this.uploadedApp = kioskApp;

        // The new app (or version) is in the list only after reloading it
        const applications$ = this.wizardService.getConfigurationApps(loaded.configuration.id!);

        this.apply(kioskConfiguration(kioskApp), applications$, (apps) =>
          this.installKioskApp(apps, kioskApp),
        );
      });
  }

  private finishDefaultLauncher(): void {
    if (!this.loaded) {
      return;
    }

    this.apply(
      { ...this.loaded.configuration, kioskMode: false, runDefaultLauncher: true },
      of(this.loaded.applications),
    );
  }

  // Saves the configuration if it has changed, and assigns it to the devices. The wizard is
  // still opened at login until a device connects.
  // The next steps help to enroll the first device; going back from them allows to change and save it again
  private apply(
    configuration: TConfigurationDTO,
    // Apps as saved in the configuration
    applications$: Observable<TApplicationDTO[]>,
    // Returns the apps to save, in the same order
    changeApps: (applications: TApplicationDTO[]) => TApplicationDTO[] = (applications) => applications,
  ): void {
    this.isBusy.set(true);
    applications$
      .pipe(
        take(1),
        switchMap((source) => {
          const applications = changeApps(source);
          const isAppsChanged = applications.some((app, i) => this.isAppChanged(app, source[i]));
          // Nothing to save: enrolled devices aren't notified
          if (!isAppsChanged && !this.isConfigurationChanged(configuration)) {
            return of(configuration);
          }

          return this.confirmChange(configuration, isAppsChanged).pipe(
            // Cancelled: stay on this step, nothing is saved
            filter(Boolean),
            switchMap(() => this.wizardService.saveConfiguration(configuration, applications)),
            // After Back, the changes are compared with what is saved now
            tap((saved) => {
              if (saved && this.loaded) {
                this.loaded = { ...this.loaded, configuration };
                this.sourceApplications = applications;
              }
            }),
          );
        }),
        // null: rejected by the server, the error is already shown
        filter((saved) => !!saved),
        switchMap((saved) =>
          this.wizardService.assignToDevices(saved.id!).pipe(
            switchMap((device) =>
              device ? of(device.number) : this.wizardService.generateDeviceNumber(),
            ),
            map((number) => ({ saved, number })),
          ),
        ),
        finalize(() => this.isBusy.set(false)),
      )
      .subscribe({
        next: ({ saved, number }) => {
          this.savedConfiguration = saved;
          this.deviceNumber.setValue(number);
          this.enrolledIds = null;
          this.isApplied.set(true);
          this.goTo('reset');
        },
        // The response alert interceptor already shows server errors
        error: () => {},
      });
  }

  // Compares the settings changed by the wizard with the loaded configuration
  private isConfigurationChanged(configuration: TConfigurationDTO): boolean {
    const source = this.loaded?.configuration;
    return (
      !source ||
      !!configuration.kioskMode !== !!source.kioskMode ||
      !!configuration.runDefaultLauncher !== !!source.runDefaultLauncher ||
      configuration.contentAppId !== source.contentAppId ||
      configuration.applicationSettings !== source.applicationSettings
    );
  }

  // The app is added, removed, gets another version, or its icon is shown or hidden
  private isAppChanged(app: TApplicationDTO, source: TApplicationDTO): boolean {
    const action = app.action ?? APP_ACTION.BLOCK;
    return (
      action !== (source.action ?? APP_ACTION.BLOCK) ||
      // The icon and the version don't matter if the app isn't in the configuration
      (action !== APP_ACTION.BLOCK &&
        (!!app.showIcon !== !!source.showIcon || app.usedVersionId !== source.usedVersionId))
    );
  }

  // Asks before changing the configuration if enrolled devices use it: they get the changes immediately
  private confirmChange(
    configuration: TConfigurationDTO,
    isAppsChanged: boolean,
  ): Observable<boolean> {
    return this.wizardService.countEnrolledDevices(configuration.id!).pipe(
      take(1),
      switchMap((count) =>
        count
          ? this.dialog
              .open(ConfirmDialog, {
                width: '480px',
                data: {
                  message:
                    isAppsChanged && this.scenario.value === 'launcher'
                      ? 'wizard.launcher.change.warning'
                      : 'wizard.change.warning',
                  params: { name: configuration.name, count },
                  title: '',
                  confirmButtonText: 'button.save',
                  cancelButtonText: 'button.cancel',
                },
              })
              .afterClosed()
              .pipe(map(Boolean))
          : of(true),
      ),
    );
  }

  // Marks the kiosk app (the entry of the chosen version) as installed in the configuration
  private installKioskApp(apps: TApplicationDTO[], kioskApp: TKioskApp): TApplicationDTO[] {
    const sameApp = apps.filter((app) => app.id === kioskApp.applicationId);
    const target =
      sameApp.find(
        (app) => app.usedVersionId === kioskApp.versionId || app.latestVersion === kioskApp.versionId,
      ) ?? sameApp[0];

    return apps.map((app) =>
      app === target
        ? {
            ...app,
            action: APP_ACTION.ALLOW,
            usedVersionId: kioskApp.versionId,
            // Already installed: keep its icon setting, so the same app isn't a change
            showIcon: app.action === APP_ACTION.ALLOW ? app.showIcon : true,
          }
        : app,
    );
  }

  // Rows of the other list are skipped and stay selected
  private moveItems(
    items: TLauncherItem[],
    from: WritableSignal<TLauncherItem[]>,
    to: WritableSignal<TLauncherItem[]>,
  ): void {
    const moved = from().filter((item) => items.includes(item));
    from.update((list) => list.filter((item) => !moved.includes(item)));
    to.update((list) => [...list, ...moved].sort(compareLauncherItems));
    this.selectedItems.update((list) => list.filter((item) => !moved.includes(item)));

    // A row moved to the desktop adds all its apps. A category moved back removes them from the
    // configuration; a single app only loses its icon, as the wizard doesn't list it once removed
    this.appChecks.update((checks) => {
      const updated = new Map(checks);
      for (const item of moved) {
        for (const app of item.apps) {
          if (to === this.desktopItems || item.isCategory) {
            updated.set(app, to === this.desktopItems);
          } else {
            updated.delete(app);
          }
        }
      }
      return updated;
    });
  }

  private openLauncherStep(loaded: TWizardConfiguration): void {
    this.isBusy.set(true);
    this.applicationService
      .getCategories()
      .pipe(
        take(1),
        finalize(() => this.isBusy.set(false)),
      )
      .subscribe({
        next: (categories) => {
          this.initLauncherItems(loaded, categories);
          this.goTo('launcher');
        },
        // The response alert interceptor already shows server errors
        error: () => {},
      });
  }

  // Lists the apps installed by the configuration, except the launcher itself (the main app).
  // The apps having a category are listed as one row named after it
  private initLauncherItems(
    loaded: TWizardConfiguration,
    categories: TApplicationCategory[],
  ): void {
    this.sourceApplications = loaded.applications;
    const mainAppId = loaded.configuration.mainAppId;
    const applications = loaded.applications.filter(
      (app) => app.usedVersionId !== mainAppId && app.latestVersion !== mainAppId,
    );
    const apps = applications.filter((app) => app.action === APP_ACTION.ALLOW);
    // Apps missing in the configuration: shown only as a part of their category.
    // An app may have several entries (versions): skip it if one of them is in the configuration
    const linkedIds = new Set(
      loaded.applications.filter((app) => app.action !== APP_ACTION.BLOCK).map((app) => app.id),
    );
    const missingApps = applications.filter((app) => !linkedIds.has(app.id));

    const items: TLauncherItem[] = [
      ...categories.map(({ id, name }) => ({
        name: this.translateService.instant(`application.category.${name}`),
        isCategory: true,
        apps: [...apps, ...missingApps]
          .filter((app) => app.categoryId === id)
          .sort((a, b) => a.name.localeCompare(b.name)),
      })),
      ...apps
        // Services having no icon by default would only confuse the user; they stay in the configuration
        .filter((app) => !app.categoryId && (app.showIcon || app.defaultShowIcon))
        .map((app) => ({ name: app.name, isCategory: false, apps: [app] })),
    ]
      .filter((item) => item.apps.length)
      .sort(compareLauncherItems);

    // A category is on the desktop if the icon of at least one of its allowed apps is shown
    this.appChecks.set(new Map(apps.filter((app) => app.showIcon).map((app) => [app, true])));
    const isOnDesktop = (item: TLauncherItem) => item.apps.some((app) => this.appChecks().get(app));
    this.desktopItems.set(items.filter(isOnDesktop));
    this.availableItems.set(items.filter((item) => !isOnDesktop(item)));
    this.selectedItems.set([]);
  }

  private uploadApk(file: File | null): void {
    this.uploadAbort$.next();
    this.uploadResult.set(null);
    this.uploadedApp = null;

    if (!file) {
      this.uploadStatus.set('idle');
      return;
    }

    this.uploadStatus.set('uploading');
    this.uploadProgress.set(0);

    this.applicationService
      .uploadFileWithProgress(file)
      .pipe(
        this.untilDestroyed(),
        takeUntil(this.uploadAbort$),
        trackUploadProgress<TFileUploadResult>(this.uploadStatus, this.uploadProgress),
      )
      .subscribe({
        next: (result) => {
          // Not an APK: nothing to install
          if (!result.fileDetails) {
            this.uploadStatus.set('error');
            this.snackBarService.error('wizard.kiosk.apk.invalid');
            return;
          }
          this.uploadResult.set(result);
          this.uploadStatus.set('success');
        },
        error: (err) => {
          this.uploadStatus.set('error');
          this.snackBarService.error(err?.message || 'error.size.limit.exceeded');
        },
      });
  }

  // Same format as in the configuration list: "key": "value" pairs without braces
  private parseQrParameters(input: string | null | undefined): Record<string, string> | undefined {
    if (!input) {
      return undefined;
    }

    try {
      return JSON.parse('{' + input.replace(/,\s*$/, '').replace(/\\n/g, '') + '}');
    } catch {
      return undefined;
    }
  }
}
