import { Component, effect, inject, OnInit, ChangeDetectionStrategy } from '@angular/core';
import { ReactiveFormsModule } from '@angular/forms';
import {
  BaseComponent,
  Checkbox,
  ColorInputComponent,
  Selector,
  TextInputComponent,
  TranslatePipe,
} from 'hmdm-ui-kit';
import { DesktopOptionsService } from '../../../shared/services/desktop-options.service';
import { ConfigurationDesignFormConfig } from '../../configs/configuration-design-form.config';
import { ICON_SIZE_OPTIONS } from '../../const/icon-size-options.const';
import { ORIENTATION_OPTIONS } from '../../const/orientation-options.const';
import { ConfigurationDetailsFacadeService } from '../../services/configuration-details-facade.service';
import { TConfigurationDesignFormValue } from '../../types/configuration-design-form.type';

@Component({
  selector: 'core-configuration-design',
  templateUrl: './configuration-design.html',
  styleUrl: './configuration-design.scss',
  changeDetection: ChangeDetectionStrategy.Eager,
  imports: [
    ReactiveFormsModule,
    Checkbox,
    TextInputComponent,
    Selector,
    TranslatePipe,
    ColorInputComponent,
  ],
})
export class ConfigurationDesign extends BaseComponent implements OnInit {
  private readonly configurationDesignFormConfig = inject(ConfigurationDesignFormConfig);
  private readonly configurationDetailsFacadeService = inject(ConfigurationDetailsFacadeService);
  private readonly desktopOptionsService = inject(DesktopOptionsService);

  // Icon and font sizes have the same options
  sizeOptions = ICON_SIZE_OPTIONS;
  desktopOptions = this.desktopOptionsService.desktopOptions;
  orientationOptions = ORIENTATION_OPTIONS;
  formGroup = this.configurationDesignFormConfig.getFormGroup();

  get formValue(): TConfigurationDesignFormValue {
    return this.formGroup.getRawValue();
  }

  constructor() {
    super();

    effect(() => {
      const config = this.configurationDetailsFacadeService.currentConfiguration();

      if (config) {
        this.formGroup.patchValue(config, { emitEvent: false });
        this.updateDesignControlsState();
      }
    });
  }

  ngOnInit(): void {
    this.initFormListeners();
  }

  private initFormListeners(): void {
    this.formGroup.valueChanges.pipe(this.untilDestroyed()).subscribe(() => {
      this.configurationDetailsFacadeService.setConfigurationDesign(this.formValue);
    });

    // Lock or unlock the design fields when "Use default design settings" is toggled
    this.formGroup.controls.useDefaultDesignSettings.valueChanges
      .pipe(this.untilDestroyed())
      .subscribe(() => this.updateDesignControlsState());
  }

  // Values are kept (not reset) so custom design is restored when the checkbox is cleared
  private updateDesignControlsState(): void {
    const useDefault = this.formGroup.controls.useDefaultDesignSettings.value;
    const controls = this.formGroup.controls;

    [
      controls.backgroundColor,
      controls.textColor,
      controls.backgroundImageUrl,
      controls.iconSize,
      controls.iconSizeCustom,
      controls.fontSize,
      controls.fontSizeCustom,
      controls.desktopHeader,
      controls.desktopHeaderTemplate,
    ].forEach((control) =>
      useDefault ? control.disable({ emitEvent: false }) : control.enable({ emitEvent: false }),
    );
  }
}
