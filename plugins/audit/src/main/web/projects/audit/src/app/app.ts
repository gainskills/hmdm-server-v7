import { Component, ChangeDetectionStrategy } from '@angular/core';
import { Main } from './audit/pages/main/main';

@Component({
  selector: 'audit-root',
  templateUrl: './app.html',
  styleUrl: './app.scss',
  changeDetection: ChangeDetectionStrategy.Eager,
  imports: [Main],
})
export class Plugin {}
