import { Component } from '@angular/core';
import { TranslatePipe } from 'hmdm-ui-kit';

// Shows how to start the QR code installer: reset the device in its settings,
// tap the welcome screen 6 times, the scanner opens. Decorative: the text of the step says the same
@Component({
  selector: 'core-device-setup-animation',
  templateUrl: './device-setup-animation.html',
  // The colors are the same as in the scenario pictures
  styleUrls: ['../scenario-picture/scenario-picture.scss', './device-setup-animation.scss'],
  imports: [TranslatePipe],
})
export class DeviceSetupAnimation {
  // Numbers of the taps on the welcome screen
  readonly taps = [1, 2, 3, 4, 5, 6];
}
