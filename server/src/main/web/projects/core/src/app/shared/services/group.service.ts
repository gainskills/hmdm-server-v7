import { Injectable } from '@angular/core';
import { TGroup } from '../types/group.type';
import { SessionList } from './session-list';

@Injectable({
  providedIn: 'root',
})
export class GroupService extends SessionList<TGroup> {
  readonly allGroups = this.all;
  readonly groupsOptions = this.options;

  constructor() {
    super('rest/private/groups/search');
  }
}
