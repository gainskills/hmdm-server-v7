import { Injectable } from '@angular/core';
import { BooleanCell, TTableConfig } from 'hmdm-ui-kit';
import { RuleActionsCell } from '../components/rule-actions-cell/rule-actions-cell';

@Injectable({
  providedIn: 'root',
})
export class RulesTableConfig {
  getConfig(): TTableConfig {
    return {
      columns: [
        {
          field: 'name',
          title: 'plugin.devicelog.settings.rules.heading.name',
        },
        {
          field: 'active',
          title: 'plugin.devicelog.settings.rules.heading.active',
          width: '80px',
          maxWidth: '80px',
          headerAlign: 'center',
          cellRenderer: BooleanCell,
        },
        {
          field: 'severity',
          title: 'plugin.devicelog.settings.rules.heading.severity',
          width: '104px',
          maxWidth: '104px',
        },
        {
          field: 'filter',
          title: 'plugin.devicelog.settings.rules.heading.filter',
        },
        {
          field: 'applicationPkg',
          title: 'plugin.devicelog.settings.rules.heading.application',
        },
        {
          field: 'configurationName',
          title: 'plugin.devicelog.settings.rules.heading.configuration',
        },
        {
          field: 'groupName',
          title: 'plugin.devicelog.settings.rules.heading.group',
        },
        {
          field: 'actions',
          title: '',
          width: '120px',
          cellRenderer: RuleActionsCell,
          stickyEnd: true,
        },
      ],
    };
  }
}
