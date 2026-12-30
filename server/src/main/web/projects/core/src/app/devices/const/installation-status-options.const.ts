import { TOption } from 'hmdm-ui-kit';

export const INSTALLATION_STATUS_OPTIONS: TOption<string>[] = [
  {
    viewValue: 'form.devices.selection.install.status.success',
    value: 'SUCCESS',
  },
  {
    viewValue: 'form.devices.selection.install.status.version.mismatch',
    value: 'VERSION_MISMATCH',
  },
  {
    viewValue: 'form.devices.selection.install.status.failure',
    value: 'FAILURE',
  },
];
