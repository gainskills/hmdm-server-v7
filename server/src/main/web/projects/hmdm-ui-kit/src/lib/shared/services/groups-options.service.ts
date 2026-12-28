import { NamedOptionsService } from './named-options.service';

export class GroupsOptionsService extends NamedOptionsService {
  protected readonly url = 'rest/private/groups/search';

  get groupsOptions() {
    return this.options;
  }
}
