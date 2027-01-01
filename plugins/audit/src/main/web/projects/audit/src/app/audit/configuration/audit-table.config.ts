import { Injectable } from '@angular/core';
import { DatetimeCell, TranslateCell, TTableConfig } from 'hmdm-ui-kit';
import { AuditDetailsCell } from '../components/audit-details-cell/audit-details-cell';
import { AuditResultCell } from '../components/audit-result-cell/audit-result-cell';

@Injectable()
export class AuditTableConfig {
  getConfig(): TTableConfig {
    return {
      columns: [
        {
          title: 'table.heading.plugin.audit.dateTime',
          field: 'createTime',
          width: '168px',
          maxWidth: '168px',
          cellRenderer: DatetimeCell,
        },
        {
          title: 'table.heading.plugin.audit.user',
          field: 'login',
          width: '140px',
          maxWidth: '180px',
        },
        {
          title: 'table.heading.plugin.audit.ipAddress',
          field: 'ipAddress',
          width: '140px',
          maxWidth: '160px',
        },
        {
          title: 'table.heading.plugin.audit.action',
          field: 'action',
          cellRenderer: TranslateCell,
        },
        {
          title: 'table.heading.plugin.audit.result',
          field: 'errorCode',
          width: '104px',
          maxWidth: '104px',
          cellRenderer: AuditResultCell,
        },
        {
          title: 'plugin.audit.button.details',
          field: 'details',
          width: '80px',
          maxWidth: '80px',
          headerAlign: 'end',
          stickyEnd: true,
          cellRenderer: AuditDetailsCell,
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
