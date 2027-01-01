import { Injectable } from '@angular/core';
import { DatetimeCell, TTableConfig } from 'hmdm-ui-kit';

@Injectable({
  providedIn: 'root',
})
export class LogsTableConfig {
  getConfig(): TTableConfig {
    return {
      columns: [
        {
          field: 'createTime',
          title: 'table.heading.plugin.devicelog.dateTime',
          width: '168px',
          maxWidth: '168px',
          cellRenderer: DatetimeCell,
        },
        {
          field: 'deviceNumber',
          title: 'table.heading.plugin.devicelog.deviceNumber',
          width: '120px',
          maxWidth: '160px',
        },
        {
          field: 'applicationPkg',
          title: 'table.heading.plugin.devicelog.app',
          width: '180px',
          maxWidth: '220px',
        },
        {
          field: 'severity',
          title: 'table.heading.plugin.devicelog.severity',
          width: '104px',
          maxWidth: '104px',
        },
        {
          field: 'message',
          title: 'table.heading.plugin.devicelog.message',
        },
      ],
      paginator: {
        pageSizeOptions: [10, 20, 50],
        pageSize: 50,
      },
      trackBy: 'id',
    };
  }
}
