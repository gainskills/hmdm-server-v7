import { Component, input } from '@angular/core';
import { TWizardScenario } from '../../services/enrollment-wizard.service';

// Shows what the device looks like in the given mode. Decorative: the option text says the same
@Component({
  selector: 'core-scenario-picture',
  templateUrl: './scenario-picture.html',
  styleUrl: './scenario-picture.scss',
})
export class ScenarioPicture {
  readonly scenario = input.required<TWizardScenario>();
}
