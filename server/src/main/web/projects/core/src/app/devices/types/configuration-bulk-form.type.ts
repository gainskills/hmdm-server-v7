import { TToFormGroup } from 'hmdm-ui-kit';

export type TConfigurationBulkFormValue = {
  configurationId: number | null;
};

export type TConfigurationBulkForm = TToFormGroup<TConfigurationBulkFormValue>;
