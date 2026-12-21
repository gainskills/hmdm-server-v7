import { TOption } from 'hmdm-ui-kit';

export const ICON_SIZE_OPTIONS: TOption<string>[] = [
  { value: 'SMALL', viewValue: 'form.configuration.settings.design.icon.small' },
  { value: 'MEDIUM', viewValue: 'form.configuration.settings.design.icon.medium' },
  { value: 'LARGE', viewValue: 'form.configuration.settings.design.icon.large' },
  // The size in percent is entered in a separate field
  { value: 'CUSTOM', viewValue: 'form.configuration.settings.design.size.custom' },
];

// Limits of a custom icon or font size, in percent
export const CUSTOM_SIZE_MIN = 50;
export const CUSTOM_SIZE_MAX = 300;
