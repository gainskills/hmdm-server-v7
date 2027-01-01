import { Injectable } from '@angular/core';
import { TTableConfig } from 'hmdm-ui-kit';
import { TaskActionsCell } from '../components/task-actions-cell/task-actions-cell';

@Injectable({
  providedIn: 'root',
})
export class TasksTableConfig {
  getConfig(): TTableConfig {
    return {
      columns: [
        {
          field: 'messageType',
          title: 'table.heading.plugin.push.messageType',
        },
        {
          field: 'payload',
          title: 'table.heading.plugin.push.payload',
        },
        {
          field: 'comment',
          title: 'table.heading.plugin.push.comment',
        },
        {
          field: 'scope',
          title: 'table.heading.plugin.push.scope',
        },
        {
          field: 'target',
          title: 'table.heading.plugin.push.target',
        },
        {
          field: 'min',
          title: 'table.heading.plugin.push.min',
          width: '68px',
          maxWidth: '68px',
        },
        {
          field: 'hour',
          title: 'table.heading.plugin.push.hour',
          width: '68px',
          maxWidth: '68px',
        },
        {
          field: 'day',
          title: 'table.heading.plugin.push.day',
          width: '68px',
          maxWidth: '68px',
        },
        {
          field: 'weekday',
          title: 'table.heading.plugin.push.weekday',
          width: '80px',
          maxWidth: '80px',
        },
        {
          field: 'month',
          title: 'table.heading.plugin.push.month',
          width: '72px',
          maxWidth: '72px',
        },
        {
          title: 'table.heading.device.actions',
          width: '104px',
          headerAlign: 'end',
          cellRenderer: TaskActionsCell,
          stickyEnd: true,
        },
      ],
      paginator: {
        pageSizeOptions: [10, 20, 50],
        pageSize: 50,
      },
    };
  }
}
