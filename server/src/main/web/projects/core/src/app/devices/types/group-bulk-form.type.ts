import { TToFormGroup } from 'hmdm-ui-kit';

export type TGroupBulkFormValue = {
  groups: number[];
  action: 'set' | 'remove';
};

export type TGroupBulkForm = TToFormGroup<TGroupBulkFormValue>;
