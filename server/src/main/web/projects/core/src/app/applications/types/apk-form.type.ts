import { TToFormGroup } from 'hmdm-ui-kit';

export type TApkFormValue = {
  arch: string;
  name: string;
  pkg: string;
  runAfterInstall: boolean;
  runAtBoot: boolean;
  system: boolean;
  url: string;
  version: string;
  file: File | null;
  // Pre-selects "Install" for a new version of an existing app where the app is installed
  autoUpdate: boolean;
  versionCode?: number;
  versionExists?: boolean;
  useKiosk?: boolean;
};

export type TApkForm = TToFormGroup<Omit<TApkFormValue, 'versionCode' | 'versionExists' | 'useKiosk'>>;
