import { Injectable } from '@angular/core';
import { DatetimeCell, TTableConfig } from 'hmdm-ui-kit';

@Injectable({
  providedIn: 'root',
})
export class DynamicTableConfig {
  getConfig(): TTableConfig {
    return {
      columns: [
        {
          field: 'latestUpdateTime',
          title: 'plugin.deviceinfo.title.time',
          width: '168px',
          maxWidth: '168px',
          cellRenderer: DatetimeCell,
        },
      ],
      paginator: {
        pageSizeOptions: [10, 20, 50],
        pageSize: 50,
      },
    };
  }
}
