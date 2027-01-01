import { Type } from '@angular/core';
import { BaseCellRenderer } from '../base/base-cell-renderer';

export type TColumnConfig<T = any> = {
  field?: keyof T | (string & {});
  title: string;
  cellRenderer?: Type<BaseCellRenderer<T>>;
  cellRendererParams?: any;
  width?: string;
  minWidth?: string;
  maxWidth?: string;
  sortable?: boolean;
  /** Custom comparator for client-side sorting. Receives two row objects, returns negative/zero/positive. */
  comparator?: (a: T, b: T) => number;
  sticky?: boolean;
  stickyEnd?: boolean;
  /** Horizontal alignment of the header title. Default: 'start'. */
  headerAlign?: 'start' | 'center' | 'end';
};
