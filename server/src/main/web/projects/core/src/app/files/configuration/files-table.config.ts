import { Injectable } from '@angular/core';
import { BooleanCell, DatetimeCell, TTableConfig } from 'hmdm-ui-kit';
import { FilesActionCell } from '../components/files-action-cell/files-action-cell';
import { SizeCell } from '../components/size-cell/size-cell';

@Injectable({
  providedIn: 'root',
})
export class FilesTableConfig {
  /**
   * @param sizeTitle Title (or translation key) of the Size column, may include the free storage quota.
   */
  getConfig(sizeTitle: string = 'table.heading.file.size'): TTableConfig {
    return {
      columns: [
        {
          field: 'filePath',
          title: 'table.heading.file.name',
        },
        {
          field: 'description',
          title: 'table.heading.file.comment',
        },
        {
          field: 'uploadTime',
          title: 'table.heading.file.update.time',
          width: '168px',
          cellRenderer: DatetimeCell,
        },
        {
          field: 'external',
          title: 'table.heading.file.external',
          width: '88px',
          maxWidth: '88px',
          headerAlign: 'center',
          cellRenderer: BooleanCell,
        },
        {
          field: 'replaceVariables',
          title: 'table.heading.file.variable',
          width: '96px',
          maxWidth: '96px',
          headerAlign: 'center',
          cellRenderer: BooleanCell,
        },
        {
          field: 'size',
          title: sizeTitle,
          width: '112px',
          cellRenderer: SizeCell,
          headerAlign: 'end',
        },
        {
          field: 'actions',
          title: 'table.heading.file.actions',
          cellRenderer: FilesActionCell,
          headerAlign: 'end',
          stickyEnd: true,
          width: '164px',
        },
      ],
    };
  }
}
