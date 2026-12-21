// @@IF_DEVICE_ACTION@@
import { Component, inject } from '@angular/core';
import { ActivatedRoute } from '@angular/router';
// @@END_DEVICE_ACTION@@
// @@IF_NO_DEVICE_ACTION@@
import { Component } from '@angular/core';
// @@END_NO_DEVICE_ACTION@@
import { MatCardModule, TranslatePipe } from 'hmdm-ui-kit';

@Component({
  selector: '__PLUGIN_ID__-functions',
  templateUrl: './functions.html',
  styleUrl: './functions.scss',
  imports: [MatCardModule, TranslatePipe],
})
export class Functions {
// @@IF_DEVICE_ACTION@@
  private readonly activatedRoute = inject(ActivatedRoute);

  // Passed by the core application when the plugin is opened as an action for device
  deviceNumber: string | null = this.activatedRoute.snapshot.queryParams['deviceNumber'] || null;
// @@END_DEVICE_ACTION@@
}
