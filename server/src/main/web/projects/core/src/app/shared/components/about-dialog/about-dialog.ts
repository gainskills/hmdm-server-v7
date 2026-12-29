import { Component, ChangeDetectionStrategy, inject } from '@angular/core';
import { DialogBase, DialogTemplate, MatButtonModule, RebrandingService, TranslatePipe } from 'hmdm-ui-kit';
import { environment } from '../../../../environments/environment';
import { MatDivider } from '@angular/material/divider';

@Component({
  selector: 'core-about-dialog',
  templateUrl: './about-dialog.html',
  styleUrl: './about-dialog.scss',
  changeDetection: ChangeDetectionStrategy.Eager,
  imports: [DialogTemplate, TranslatePipe, MatButtonModule, MatDivider],
})
export class AboutDialog extends DialogBase {
  readonly rebranding = inject(RebrandingService).rebranding;
  readonly logoUrl = `${environment.baseApiUrl}rest/public/brand/logo`;
  plugins = (window as any)['__DYNPLUGINS__'];
  version = environment.version;

  override onSave(): void {}
}
