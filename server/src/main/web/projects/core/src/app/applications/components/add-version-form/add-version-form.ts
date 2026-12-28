import {
  Component,
  DestroyRef,
  inject,
  signal,
  OnInit,
  OnDestroy,
  ChangeDetectionStrategy,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ReactiveFormsModule } from '@angular/forms';
import { Subject, takeUntil } from 'rxjs';
import {
  Checkbox,
  FileInputComponent,
  // Selector, // Native code field is hidden in the template
  TextInputComponent,
  TranslatePipe,
} from 'hmdm-ui-kit';
import { VersionFormConfig } from '../../configuration/version-form.config';
import { APPLICATION_ARCHITECTURE_OPTIONS } from '../../const/application-architecture-options.const';
import { TVersionFormValue } from '../../types/version-form.type';
import { ApplicationService } from '../../../entity/application/services/application.service';
import { TFileUploadResult } from '../../../entity/application/types/file-upload-result.type';
import { SnackBarService } from '../../../shared/services/snack-bar.service';
// Upload progress UI and state handling shared with ApkForm
import { UploadStatusComponent } from '../../../shared/components/upload-status/upload-status';
import { TUploadStatus } from '../../../shared/types/upload-status.type';
import { trackUploadProgress } from '../../../shared/utils/track-upload-progress';

@Component({
  selector: 'core-add-version-form',
  templateUrl: './add-version-form.html',
  styleUrl: './add-version-form.scss',
  changeDetection: ChangeDetectionStrategy.Eager,
  imports: [
    ReactiveFormsModule,
    TextInputComponent,
    // Selector, // Native code field is hidden in the template
    FileInputComponent,
    Checkbox,
    TranslatePipe,
    UploadStatusComponent,
  ],
})
export class AddVersionForm implements OnInit {
  private readonly versionFormConfig = inject(VersionFormConfig);
  private readonly applicationService = inject(ApplicationService);
  private readonly snackBarService = inject(SnackBarService);
  private readonly destroyRef = inject(DestroyRef);
  private readonly destroy$ = new Subject<void>();
  // Cancels the running upload when the file is replaced or cleared
  private readonly uploadAbort$ = new Subject<void>();

  formGroup = this.versionFormConfig.getFormGroup();

  architectureOptions = APPLICATION_ARCHITECTURE_OPTIONS;

  uploadProgress = signal<number | null>(null);
  uploadStatus = signal<TUploadStatus>('idle');
  fileSelected = signal(false);
  fileName = signal<string | null>(null);
  uploadedFileServerPath = signal<string | null>(null);
  apkDetails = signal<TFileUploadResult | null>(null);

  ngOnInit(): void {
    this.formGroup
      .get('file')
      ?.valueChanges.pipe(takeUntil(this.destroy$))
      .subscribe((file: File | null) => {
        if (file) {
          this.onFileSelected(file);
        } else {
          this.onFileCleared();
        }
      });
  }

  getFormValue(): TVersionFormValue | null {
    if (this.formGroup.invalid) {
      this.formGroup.markAllAsTouched();
      return null;
    }
    return this.formGroup.value as TVersionFormValue;
  }

  isFormValid(): boolean {
    return this.formGroup.valid;
  }

  // A file is chosen but not uploaded yet: the version can't be saved
  isUploadPending(): boolean {
    return !!this.formGroup.controls.file.value && !this.uploadedFileServerPath();
  }

  onFileSelected(file: File): void {
    this.uploadAbort$.next();
    this.fileSelected.set(true);
    this.fileName.set(file.name);
    this.uploadedFileServerPath.set(null);
    this.apkDetails.set(null);
    this.uploadStatus.set('uploading');
    this.uploadProgress.set(0);

    this.formGroup.patchValue({ url: '' });

    // Upload with progress events so the user sees how far a large APK has got
    this.applicationService
      .uploadFileWithProgress(file)
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        takeUntil(this.uploadAbort$),
        trackUploadProgress<TFileUploadResult>(this.uploadStatus, this.uploadProgress),
      )
      .subscribe({
        next: (uploadResult) => {
          this.uploadStatus.set('success');
          this.uploadedFileServerPath.set(uploadResult.serverPath);
          this.apkDetails.set(uploadResult);

          if (uploadResult.fileDetails) {
            this.formGroup.patchValue({
              version: uploadResult.fileDetails.version,
              arch: uploadResult.fileDetails.arch || '',
            });
          }
        },
        error: (error) => {
          // Keep the error visible; Save stays disabled until another file is uploaded
          this.uploadStatus.set('error');
          this.snackBarService.error(error?.message || 'error.size.limit.exceeded');
        },
      });
  }

  onFileCleared(): void {
    this.uploadAbort$.next();
    this.fileSelected.set(false);
    this.fileName.set(null);
    this.uploadedFileServerPath.set(null);
    this.apkDetails.set(null);
    this.uploadProgress.set(null);
    this.uploadStatus.set('idle');
  }

  getUploadedFileServerPath(): string | null {
    return this.uploadedFileServerPath();
  }

  getAPKDetails(): TFileUploadResult | null {
    return this.apkDetails();
  }
}
