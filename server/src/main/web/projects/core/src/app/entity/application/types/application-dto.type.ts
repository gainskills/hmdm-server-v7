export type TApplicationDTO = {
  action: number;
  arch: string | null;
  bottom: boolean;
  /** null: no category */
  categoryId: number | null;
  common: boolean;
  commonApplication: boolean;
  configurations: any[];
  customerId: number;
  customerName: string;
  /** The icon is shown by default, regardless of the configuration; only in the configuration's app list */
  defaultShowIcon?: boolean;
  deletionProhibited: boolean;
  filePath: string | null;
  iconId: number | null;
  iconText: string | null;
  id: number;
  intent: string | null;
  keyCode: number | null;
  latestVersion: number;
  latestVersionText: string | null;
  longTap: boolean;
  name: string;
  outdated: boolean;
  pkg: string;
  remove: boolean;
  runAfterInstall: boolean;
  runAtBoot: boolean;
  selected: boolean;
  showIcon: boolean;
  skipVersion: boolean;
  split: boolean;
  system: boolean;
  type: string;
  url: string | null;
  urlArm64: string | null;
  urlArmeabi: string | null;
  useKiosk: boolean;
  usedVersionId: number;
  version: string;
  versionCode: number;
  screenOrder: number | null;
  actionChanged?: boolean;
  /** Total size of all locally stored version files, in bytes */
  size?: number;
};
