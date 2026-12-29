import { TToFormGroup } from 'hmdm-ui-kit';

export type TVersionFormValue = {
  version: string;
  arch: string;
  url: string;
  file: File | null;
  autoUpdate: boolean;
};

export type TVersionForm = TToFormGroup<TVersionFormValue>;
