import {
  Component,
  computed,
  effect,
  inject,
  input,
  InputSignal,
  OnInit,
  output,
  OutputEmitterRef,
  signal,
  viewChild,
  WritableSignal,
  ChangeDetectionStrategy,
} from '@angular/core';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { MatDivider } from '@angular/material/divider';
import { BaseComponent, MatButtonModule, Selector, TOption, TranslatePipe } from 'hmdm-ui-kit';
import { APPLICATION_TYPE_OPTIONS } from '../../const/application-type-options.const';
import { ICON_APPLICATION_TYPES } from '../../const/icon-application-types.const';
import {
  TApplicationFormEmitValue,
  TApplicationFormValue,
} from '../../types/application-form.type';
import { TApplicationIconFormValue } from '../../types/application-icon-form.type';
import { ApkForm } from '../apk-form/apk-form';
import { ApplicationIconForm } from '../application-icon-form/application-icon-form';
import { SystemActionForm } from '../system-action-form/system-action-form';
import { WebPageForm } from '../web-page-form/web-page-form';
import { ApplicationService } from '../../../entity/application/services/application.service';
import { TApplicationDTO } from '../../../entity/application/types/application-dto.type';
import { TApplicationType } from '../../../entity/application/types/application-type.type';
import { TFileUploadResult } from '../../../entity/application/types/file-upload-result.type';

// Not null: mat-select shows an empty field instead of the text of an option with the null value
const NO_CATEGORY = 0;

@Component({
  selector: 'core-application-form',
  templateUrl: './application-form.html',
  styleUrl: './application-form.scss',
  changeDetection: ChangeDetectionStrategy.Eager,
  imports: [
    ReactiveFormsModule,
    Selector,
    TranslatePipe,
    MatButtonModule,
    MatDivider,
    SystemActionForm,
    ApkForm,
    WebPageForm,
    ApplicationIconForm,
  ],
})
export class ApplicationForm extends BaseComponent implements OnInit {
  private readonly applicationService = inject(ApplicationService);
  private readonly apkForm = viewChild(ApkForm);
  private readonly webPageForm = viewChild(WebPageForm);
  private readonly systemActionForm = viewChild(SystemActionForm);
  private readonly iconForm = viewChild(ApplicationIconForm);

  // APK upload not finished; only the 'app' type has an upload
  uploadPending = computed(() => this.apkForm()?.uploadPending() ?? false);

  initialValue: InputSignal<TApplicationDTO | null> = input<TApplicationDTO | null>(null);

  formChange: OutputEmitterRef<TApplicationFormEmitValue | null> = output();

  typeControl = new FormControl<string | null>('app');
  typesOptions = APPLICATION_TYPE_OPTIONS;
  categoryControl = new FormControl<number>(NO_CATEGORY, { nonNullable: true });
  categoryOptions: WritableSignal<TOption<number>[]> = signal([
    { value: NO_CATEGORY, viewValue: 'form.application.category.none' },
  ]);
  type: WritableSignal<TApplicationType> = signal<TApplicationType>('app');
  initialIconValue: WritableSignal<TApplicationIconFormValue | null> =
    signal<TApplicationIconFormValue | null>(null);

  iconFormValue: TApplicationIconFormValue | null = null;
  applicationFormValue: TApplicationFormValue | null = null;

  // An APK of an existing app is saved as its new version, the app category is not changed
  private readonly categoryLock = effect(() => {
    if (this.apkForm()?.existingAppFound()) {
      this.categoryControl.disable({ emitEvent: false });
    } else {
      this.categoryControl.enable({ emitEvent: false });
    }
  });

  ngOnInit(): void {
    this.applicationService
      .getCategories()
      .pipe(this.untilDestroyed())
      .subscribe((categories) => {
        this.categoryOptions.update((options) => [
          ...options,
          ...categories.map(({ id, name }) => ({
            value: id,
            viewValue: `application.category.${name}`,
          })),
        ]);
      });

    if (this.initialValue()) {
      this.categoryControl.setValue(this.initialValue()!.categoryId ?? NO_CATEGORY);
      this.typeControl.setValue(this.initialValue()!.type);
      this.typeControl.disable();
      this.type.set(this.initialValue()!.type as TApplicationType);

      this.initialIconValue.set({
        showIcon: !!this.initialValue()!.showIcon,
        iconId: this.initialValue()!.iconId || null,
        iconText: this.initialValue()!.iconText || null,
      });
      this.iconFormValue = this.initialIconValue();
    }

    this.categoryControl.valueChanges
      .pipe(this.untilDestroyed())
      .subscribe(() => this.emitFormChange());

    this.typeControl.valueChanges.pipe(this.untilDestroyed()).subscribe(() => {
      const type = (this.typeControl.value ?? 'app') as TApplicationType;

      this.type.set(type);
      this.applicationFormValue = null;

      if (ICON_APPLICATION_TYPES.includes(type)) {
        this.iconForm()?.setShowIcon(true);
      }

      this.emitFormChange();
    });
  }

  onUploadSuccess(result: TFileUploadResult): void {
    this.iconForm()?.setShowIcon(result.application?.showIcon ?? true);
    if (result.application) {
      this.categoryControl.setValue(result.application.categoryId ?? NO_CATEGORY);
    }
  }

  onApplicationFormChange($event: TApplicationFormValue | null): void {
    this.applicationFormValue = $event;
    this.emitFormChange();
  }

  onIconFormChange($event: TApplicationIconFormValue | null): void {
    this.iconFormValue = $event;
    this.emitFormChange();
  }

  markAllAsTouched(): void {
    this.typeControl.markAsTouched();

    this.apkForm()?.formGroup.markAllAsTouched();
    this.webPageForm()?.formGroup.markAllAsTouched();
    this.systemActionForm()?.formGroup.markAllAsTouched();
    this.iconForm()?.formGroup.markAllAsTouched();
  }

  private emitFormChange(): void {
    if (!this.applicationFormValue) {
      this.formChange.emit(null);
      return;
    }

    const typeValue = this.typeControl.value;
    if (!typeValue) {
      this.formChange.emit(null);
      return;
    }

    if (this.iconForm()?.formGroup.invalid) {
      this.formChange.emit(null);
      return;
    }

    const iconData = {
      iconId: this.iconFormValue?.iconId ?? null,
      iconText: this.iconFormValue?.iconText ?? null,
      showIcon: this.iconFormValue?.showIcon ?? false,
    };

    const formValue: TApplicationFormEmitValue = {
      ...this.getEditedRecordFields(),
      ...this.applicationFormValue,
      ...iconData,
      categoryId: this.categoryControl.value || null,
    };

    this.formChange.emit(formValue);
  }

  private getEditedRecordFields(): Partial<TApplicationDTO> {
    // latestVersion is required: the backend applies the edited URL to that version
    return this.initialValue() ?? {};
  }
}
