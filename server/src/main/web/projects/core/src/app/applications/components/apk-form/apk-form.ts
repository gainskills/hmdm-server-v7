import {
  Component,
  computed,
  inject,
  input,
  InputSignal,
  OnInit,
  output,
  OutputEmitterRef,
  signal,
  WritableSignal,
  ChangeDetectionStrategy,
} from '@angular/core';
import { ReactiveFormsModule } from '@angular/forms';
import { TranslatePipe } from '@ngx-translate/core';
import {
  BaseComponent,
  Checkbox,
  FileInputComponent,
  MatIconModule,
  TextInputComponent,
} from 'hmdm-ui-kit';
import { Subject, takeUntil } from 'rxjs';
import { EApplicationType } from '../../../entity/application/enum/application-type.enum';
import { ApkFormConfig } from '../../configuration/apk-form.config';
import { TApplicationAppValue } from '../../types/application-form.type';
import { APPLICATION_ARCHITECTURE_OPTIONS } from '../../const/application-architecture-options.const';
import { EApplicationArchitecture } from '../../../entity/application/enum/application-architecture.enum';
import { TApplicationDTO } from '../../../entity/application/types/application-dto.type';
import { ApplicationService } from '../../../entity/application/services/application.service';
import { TFileUploadResult } from '../../../entity/application/types/file-upload-result.type';
import { SettingsFacadeService } from '../../../shared/services/settings-facade.service';
import { SnackBarService } from '../../../shared/services/snack-bar.service';
// Upload progress UI and state handling shared with AddVersionForm
import { UploadStatusComponent } from '../../../shared/components/upload-status/upload-status';
import { TUploadStatus } from '../../../shared/types/upload-status.type';
import { trackUploadProgress } from '../../../shared/utils/track-upload-progress';

@Component({
  selector: 'core-apk-form',
  imports: [
    ReactiveFormsModule,
    TextInputComponent,
    Checkbox,
    TranslatePipe,
    FileInputComponent,
    MatIconModule,
    UploadStatusComponent,
  ],
  templateUrl: './apk-form.html',
  changeDetection: ChangeDetectionStrategy.Eager,
  styleUrl: './apk-form.scss',
})
export class ApkForm extends BaseComponent implements OnInit {
  initialValue: InputSignal<TApplicationDTO | null> = input<TApplicationDTO | null>(null);

  formChange: OutputEmitterRef<NoInfer<TApplicationAppValue | null>> = output();
  uploadSuccess: OutputEmitterRef<TFileUploadResult> = output();

  private readonly applicationService = inject(ApplicationService);
  private readonly apkFormConfig = inject(ApkFormConfig);
  private readonly settingsFacadeService = inject(SettingsFacadeService);
  private readonly snackBarService = inject(SnackBarService);

  architectureOptions = APPLICATION_ARCHITECTURE_OPTIONS;
  formGroup = this.apkFormConfig.getFormGroup();

  uploadProgress: WritableSignal<number | null> = signal(null);
  uploadStatus: WritableSignal<TUploadStatus> = signal('idle');
  versionExists: WritableSignal<boolean> = signal(false);
  // As in v5: "Auto update" is shown only when the uploaded APK belongs to an existing app
  existingAppFound: WritableSignal<boolean> = signal(false);

  // A chosen file is not uploaded yet (or failed): the application can't be saved
  uploadPending = computed(() =>
    ['uploading', 'processing', 'error'].includes(this.uploadStatus()),
  );

  availableSpaceWarning = computed(() => {
    const limit = this.settingsFacadeService.storageLimit();
    const settings = this.settingsFacadeService.settings();
    if (!limit || !settings || settings.sizeLimit <= 0) return null;
    const available = Math.max(0, limit.sizeLimit - limit.sizeUsed);
    return available < 100 ? available : null;
  });

  private uploadResult: TFileUploadResult | null = null;
  private readonly uploadAbort$ = new Subject<void>();

  ngOnInit(): void {
    const initialValue = this.initialValue();
    if (initialValue && initialValue.type === EApplicationType.APP) {
      const value = {
        ...initialValue,
        arch: initialValue.arch || EApplicationArchitecture.NONE,
      };
      // The URL is applied to the latest version; split APKs have per-arch URLs and can't be edited here
      this.formGroup.patchValue({ ...value, url: initialValue.url ?? '', file: null });
      this.formGroup.controls.version.disable();
      this.formGroup.controls.arch.disable();
      if (initialValue.split || initialValue.system) {
        this.formGroup.controls.url.disable();
      }
    }

    this.initFormListeners();

    if (initialValue && initialValue.type === EApplicationType.APP) {
      this.emitFormChange();
    }
  }

  private emitFormChange(): void {
    if (this.uploadStatus() === 'uploading') {
      this.formChange.emit(null);
      return;
    }

    if (this.formGroup.invalid) {
      this.formChange.emit(null);
      return;
    }

    const value = this.formGroup.getRawValue();

    this.formChange.emit({
      type: EApplicationType.APP,
      ...value,
      filePath: this.uploadResult?.serverPath ?? '',
      versionCode: this.uploadResult?.fileDetails?.versionCode,
      versionExists: this.versionExists(),
      ...(this.uploadResult?.application && { useKiosk: this.uploadResult.application.useKiosk }),
    });
  }

  private initFormListeners(): void {
    this.formGroup.valueChanges.pipe(this.untilDestroyed()).subscribe({
      next: () => this.emitFormChange(),
    });

    this.formGroup.controls.system.valueChanges.pipe(this.untilDestroyed()).subscribe({
      next: () => {
        const isSystemApp = this.formGroup.controls.system.value;

        if (isSystemApp) {
          this.formGroup.controls.runAfterInstall.disable();
          this.formGroup.controls.url.setValue('');
          this.formGroup.controls.url.disable();
          this.formGroup.controls.file.setValue(null);
          this.formGroup.controls.file.disable();
        } else {
          this.formGroup.controls.runAfterInstall.enable();
          this.formGroup.controls.url.enable();
          this.formGroup.controls.file.enable();
        }
      },
    });

    this.formGroup.controls.file.valueChanges.pipe(this.untilDestroyed()).subscribe({
      next: (rawFile) => {
        const file = rawFile as File | null;
        this.uploadAbort$.next();

        if (!file) {
          this.uploadResult = null;
          this.uploadProgress.set(null);
          // Clearing the file also clears a failed upload, so Save is no longer blocked
          this.uploadStatus.set('idle');
          this.versionExists.set(false);
          this.existingAppFound.set(false);
          return;
        }

        this.uploadStatus.set('uploading');
        this.uploadProgress.set(0);
        this.versionExists.set(false);
        this.existingAppFound.set(false);
        this.formChange.emit(null);

        this.applicationService
          .uploadFileWithProgress(file)
          .pipe(
            this.untilDestroyed(),
            takeUntil(this.uploadAbort$),
            trackUploadProgress<TFileUploadResult>(this.uploadStatus, this.uploadProgress),
          )
          .subscribe({
            next: (result) => {
              this.uploadStatus.set('success');
              this.uploadResult = result;

              // Set before patchValue: patchValue emits the form value to the parent
              if (result.exists) {
                this.versionExists.set(true);
              }

              const existingApp = result.application;
              this.existingAppFound.set(!!existingApp);
              if (existingApp) {
                // Without emitting: the 'system' listener would clear the uploaded file
                this.formGroup.controls.system.setValue(!!existingApp.system, { emitEvent: false });
                if (existingApp.system) {
                  this.formGroup.controls.runAfterInstall.disable({ emitEvent: false });
                }
              }

              if (result.fileDetails) {
                this.formGroup.patchValue({
                  ...(existingApp && {
                    runAfterInstall: !!existingApp.runAfterInstall,
                    runAtBoot: !!existingApp.runAtBoot,
                  }),
                  pkg: result.fileDetails.pkg,
                  name: result.application?.name || result.fileDetails.name,
                  version: result.fileDetails.version,
                  arch: result.fileDetails.arch ?? EApplicationArchitecture.NONE,
                });
                this.formGroup.controls.pkg.disable();
                this.formGroup.controls.version.disable();
              }

              this.uploadSuccess.emit(result);
            },
            error: (err) => {
              this.uploadStatus.set('error');
              this.snackBarService.error(err?.message || 'error.size.limit.exceeded');
            },
          });
      },
    });
  }
}
