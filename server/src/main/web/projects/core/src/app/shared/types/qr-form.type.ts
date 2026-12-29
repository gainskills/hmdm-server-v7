import { TToFormGroup } from 'hmdm-ui-kit';

export type TQrFormValue = {
  deviceId: string | null;
  useId: string | null;
  create: boolean;
  groups: number[] | null;
};

export type TQrForm = TToFormGroup<TQrFormValue>;
