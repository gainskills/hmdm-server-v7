import { ChangeDetectionStrategy, Component, computed } from '@angular/core';
import { BaseCellRenderer } from 'hmdm-ui-kit';
import { TApplicationDTO } from '../../types/application-dto.type';

@Component({
  selector: 'di-app-version-cell',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<span [class.version-mismatch]="isMismatch()">{{ displayValue() }}</span>`,
  styles: `
    .version-mismatch {
      color: var(--hmdm-danger, #c93b3b);
      font-weight: 600;
    }
  `,
})
export class AppVersionCell extends BaseCellRenderer<TApplicationDTO> {
  readonly displayValue = computed<string>(() => String(this.params().value ?? ''));

  readonly isMismatch = computed<boolean>(() => {
    const params = this.params();
    const data = params.data;
    const mode = params.provided?.['mode'] as 'installed' | 'required' | undefined;

    if (mode === 'installed') {
      return data.versionValid === false;
    }

    if (mode === 'required') {
      return !data.versionInstalled && Boolean(data.versionRequired) && data.versionRequired !== '0';
    }

    return false;
  });
}
