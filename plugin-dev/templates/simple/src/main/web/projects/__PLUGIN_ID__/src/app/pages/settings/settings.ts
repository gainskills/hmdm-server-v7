import { Component } from '@angular/core';
import { MatCardModule, TranslatePipe } from 'hmdm-ui-kit';

@Component({
  selector: '__PLUGIN_ID__-settings',
  templateUrl: './settings.html',
  styleUrl: './settings.scss',
  imports: [MatCardModule, TranslatePipe],
})
export class Settings {}
