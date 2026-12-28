import { NamedOptionsService } from './named-options.service';

export class ConfigurationsOptionsService extends NamedOptionsService {
  protected readonly url = 'rest/private/configurations/list';

  get configurationsOptions() {
    return this.options;
  }
}
