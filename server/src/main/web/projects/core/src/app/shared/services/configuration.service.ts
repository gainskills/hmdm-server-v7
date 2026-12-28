import { Injectable } from '@angular/core';
import { environment } from '../../../environments/environment';
import { TConfiguration } from '../../entity/configuration/types/configuration.type';
import { SessionList } from './session-list';

@Injectable({
  providedIn: 'root',
})
export class ConfigurationService extends SessionList<TConfiguration> {
  readonly allConfigurations = this.all;
  readonly configOptions = this.options;

  constructor() {
    super(`${environment.baseApiUrl}rest/private/configurations/list`);
  }
}
