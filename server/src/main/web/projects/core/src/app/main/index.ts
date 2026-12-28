import { Component, ChangeDetectionStrategy } from '@angular/core';
import { Wrapper } from './components/wrapper/wrapper';

@Component({
  selector: 'core-index-main',
  imports: [Wrapper],
  changeDetection: ChangeDetectionStrategy.Eager,
  template: `<core-wrapper></core-wrapper>`,
})
export class IndexMain {}
