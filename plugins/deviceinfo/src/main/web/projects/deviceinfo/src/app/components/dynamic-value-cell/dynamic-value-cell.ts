import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { BaseCellRenderer, TranslateService } from 'hmdm-ui-kit';

const STATE_FIELDS = new Set([
  'wifiState',
  'gpsState',
  'mobile1State',
  'mobile1SimState',
  'mobile2State',
  'mobile2SimState',
]);

@Component({
  selector: 'di-dynamic-value-cell',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<span>{{ displayValue() }}</span>`,
})
export class DynamicValueCell extends BaseCellRenderer {
  private readonly translateService = inject(TranslateService);

  readonly displayValue = computed<string>(() => {
    const params = this.params();
    const value = params.value;
    if (value === null || value === undefined || value === '') {
      return '';
    }

    if (typeof value === 'boolean') {
      return this.translateService.instant(`plugin.deviceinfo.boolean.${value}`);
    }

    const field = String(params.provided?.['field'] ?? '');
    if (STATE_FIELDS.has(field)) {
      const key = `plugin.deviceinfo.state.${field}.${value}`;
      const translated = this.translateService.instant(key);
      return translated === key ? String(value) : translated;
    }

    return String(value);
  });
}
