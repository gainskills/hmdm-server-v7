import { computed, inject, Injectable, linkedSignal, signal, Signal, WritableSignal } from '@angular/core';
import { finalize, Subscription, take } from 'rxjs';
import { ApplicationService } from '../../entity/application/services/application.service';
import { TApplicationDTO } from '../../entity/application/types/application-dto.type';
import { TApplicationsSearchFormValue } from '../types/applications-search-form.type';
import { UserStateService } from '../../shared/services/user-state.service';
import { SettingsFacadeService } from '../../shared/services/settings-facade.service';

@Injectable({ providedIn: 'root' })
export class ApplicationFacadeService {
  private readonly applicationService: ApplicationService = inject(ApplicationService);
  private readonly userStateService = inject(UserStateService);
  private readonly settingsFacadeService = inject(SettingsFacadeService);
  private readonly session = this.userStateService.session;
  private request?: Subscription;

  private readonly _applications = linkedSignal({
    source: this.session,
    computation: (): TApplicationDTO[] => [],
  });
  private readonly searchTerm = linkedSignal({ source: this.session, computation: () => '' });

  private readonly _formData = linkedSignal({
    source: this.session,
    computation: (): TApplicationsSearchFormValue | null => null,
  });
  get formData(): TApplicationsSearchFormValue | null {
    return this._formData();
  }
  isLoadingApplications: WritableSignal<boolean> = signal(false);
  applications: Signal<TApplicationDTO[]> = this._applications.asReadonly();
  hasCommonApps: Signal<boolean> = computed(() => this._applications().some((app) => app.common));
  applicationsTable: Signal<TApplicationDTO[]> = computed(() => {
    const applications = this._applications();
    const formData = this._formData();
    const currentCustomerId = this.userStateService.currentUser()?.customerId;

    return applications.filter((app) => {
      if (!formData?.showSystem && app.system) {
        return false;
      }

      if (formData?.showMy && app.common && app.customerId !== currentCustomerId) {
        return false;
      }

      return true;
    });
  });

  onSearchTermChange(term: string): void {
    if (this.searchTerm() === term) {
      return;
    }

    this.searchTerm.set(term);
    this.searchApplications();
  }

  onFormValueChanges(value: TApplicationsSearchFormValue): void {
    this._formData.set(value);
  }

  searchApplications(): void {
    const session = this.session();
    if (!session) return;
    this.request?.unsubscribe();
    this.isLoadingApplications.set(true);
    this.settingsFacadeService.fetchStorageLimit().subscribe();

    this.request = this.applicationService
      .search(this.searchTerm())
      .pipe(
        take(1),
        finalize(() => this.isLoadingApplications.set(false)),
      )
      .subscribe({
        next: (applications) => {
          if (session === this.session()) {
            this._applications.set(applications ?? []);
          }
        },
        error: () => {},
      });
  }
}
