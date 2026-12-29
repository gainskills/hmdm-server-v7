import { Component, ChangeDetectionStrategy } from '@angular/core';
import { Wrapper } from './components/wrapper/wrapper';

@Component({
  selector: 'core-index-main',
  imports: [Wrapper],
  changeDetection: ChangeDetectionStrategy.Eager,
  template: `<core-wrapper></core-wrapper>`,
  styles: [
    `
      :host {
        display: flex;
        flex-direction: column;
        flex: 1;
        min-height: 0;
        height: 100%;
      }
    `,
  ],
})
export class IndexMain {}
