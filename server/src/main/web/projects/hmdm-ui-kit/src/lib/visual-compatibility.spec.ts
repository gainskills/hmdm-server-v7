import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { FormControl, Validators } from '@angular/forms';
import { MatDialogRef } from '@angular/material/dialog';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { TranslateModule } from '@ngx-translate/core';
import { DialogTemplate } from './dialog/components/dialog-template/dialog-template';
import { ErrorMessage } from './controls/error-message/error-message';
import { Table } from './table/components/table/table';

@Component({
  imports: [DialogTemplate, ErrorMessage, Table],
  template: `
    <hmdm-dialog-template>
      <h2 dialog-title>Plugin title</h2>
      <div dialog-content>
        <hmdm-error-message [control]="control" />
        <button class="content-action" style="width:100%">A long localized action inside the plugin form</button>
      </div>
      <button dialog-actions (click)="saved = true">Save plugin</button>
    </hmdm-dialog-template>
    <hmdm-table [config]="config" [data]="rows" />
  `,
})
class PluginHost {
  control = new FormControl('', Validators.required);
  config = { columns: [{ field: 'name', title: 'Name' }] };
  rows = [{ name: 'Existing plugin row' }];
  saved = false;
}

describe('Shared visual compatibility', () => {
  beforeEach(() => TestBed.configureTestingModule({
    imports: [PluginHost, TranslateModule.forRoot()],
    providers: [provideNoopAnimations(), { provide: MatDialogRef, useValue: {} }],
  }));

  it('keeps existing table inputs, projected titles/actions and validation visible', () => {
    const fixture = TestBed.createComponent(PluginHost);
    fixture.detectChanges();
    const host = fixture.nativeElement as HTMLElement;
    expect(host.querySelector('[dialog-title]')?.textContent).toContain('Plugin title');
    expect(host.querySelector('td')?.textContent).toContain('Existing plugin row');
    const error = host.querySelector('mat-error') as HTMLElement;
    expect(error.textContent).toContain('validation.required');
    expect(error.getBoundingClientRect().height).toBeGreaterThan(0);
    const action = host.querySelector('[dialog-actions]') as HTMLButtonElement;
    expect(action.getBoundingClientRect().height).toBeGreaterThan(0);
    action.click();
    expect(fixture.componentInstance.saved).toBeTrue();
  });

  it('keeps plugin form content within a narrow dialog without requiring shell styles', () => {
    const fixture = TestBed.createComponent(PluginHost);
    fixture.nativeElement.style.cssText = 'display:block;width:320px';
    fixture.detectChanges();
    const host = fixture.nativeElement as HTMLElement;
    const dialog = host.querySelector('.dialog')!.getBoundingClientRect();
    const content = host.querySelector('.dialog-content')!.getBoundingClientRect();
    expect(content.right).toBeLessThanOrEqual(dialog.right);
    expect(content.left).toBeGreaterThanOrEqual(dialog.left);
  });
});
