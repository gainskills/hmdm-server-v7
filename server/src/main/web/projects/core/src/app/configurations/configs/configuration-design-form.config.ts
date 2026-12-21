import { inject, Injectable } from '@angular/core';
import { FormGroup, NonNullableFormBuilder, Validators } from '@angular/forms';
import { CUSTOM_SIZE_MAX, CUSTOM_SIZE_MIN } from '../const/icon-size-options.const';
import { TConfigurationDesignForm } from '../types/configuration-design-form.type';

@Injectable({
  providedIn: 'root',
})
export class ConfigurationDesignFormConfig {
  private readonly fb = inject(NonNullableFormBuilder);

  getFormGroup(): FormGroup<TConfigurationDesignForm> {
    return this.fb.group<TConfigurationDesignForm>({
      useDefaultDesignSettings: this.fb.control(false),
      backgroundColor: this.fb.control(null),
      textColor: this.fb.control(null),
      backgroundImageUrl: this.fb.control(null),
      iconSize: this.fb.control(null),
      // Custom sizes in percent, used if the size is CUSTOM
      iconSizeCustom: this.fb.control(null, [Validators.min(CUSTOM_SIZE_MIN), Validators.max(CUSTOM_SIZE_MAX)]),
      fontSize: this.fb.control(null),
      fontSizeCustom: this.fb.control(null, [Validators.min(CUSTOM_SIZE_MIN), Validators.max(CUSTOM_SIZE_MAX)]),
      desktopHeader: this.fb.control(null),
      desktopHeaderTemplate: this.fb.control(null),
      orientation: this.fb.control(null),
      displayStatus: this.fb.control(false),
    });
  }
}
