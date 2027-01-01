import { inject, Injectable, linkedSignal, signal, WritableSignal } from '@angular/core';
import { finalize, Observable, Subscription, take } from 'rxjs';
import { GroupsService } from '../../entity/group/services/group.service';
import { TGroupDTO } from '../../entity/group/types/group-dto.type';
import { UserStateService } from '../../shared/services/user-state.service';
import { TGroupFormValue } from '../types/group-form.type';

@Injectable({
  providedIn: 'root',
})
export class GroupFacadeService {
  private readonly groupService = inject(GroupsService);
  private readonly session = inject(UserStateService).session;
  private request?: Subscription;

  private readonly _groups = linkedSignal({ source: this.session, computation: (): TGroupDTO[] => [] });
  private readonly _searchTerm = linkedSignal({ source: this.session, computation: () => '' });

  groups = this._groups.asReadonly();
  isLoadingGroups: WritableSignal<boolean> = signal(false);

  constructor() {
    this.searchGroups();
  }

  setSearchTerm(term: string): void {
    this._searchTerm.set(term);
    this.searchGroups();
  }

  createGroup(groupData: TGroupFormValue): Observable<void> {
    return this.groupService.createGroup(groupData);
  }

  updateGroup(group: TGroupDTO): Observable<void> {
    return this.groupService.updateGroup(group);
  }

  deleteGroup(id: number): Observable<void> {
    return this.groupService.deleteGroup(id);
  }

  searchGroups(): void {
    const session = this.session();
    if (!session) return;
    this.request?.unsubscribe();
    this.isLoadingGroups.set(true);

    this.request = this.groupService
      .searchGroups(this._searchTerm())
      .pipe(
        take(1),
        finalize(() => this.isLoadingGroups.set(false)),
      )
      .subscribe({
        next: (groups) => {
          if (session === this.session()) {
            this._groups.set(groups ?? []);
          }
        },
        error: () => {},
      });
  }
}
