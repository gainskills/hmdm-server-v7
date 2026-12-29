import { computed, inject, Injectable, signal, Signal, WritableSignal } from '@angular/core';
import { PageEvent } from 'hmdm-ui-kit';
import { finalize, Observable, take } from 'rxjs';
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

  private _applications: WritableSignal<TApplicationDTO[]> = signal([]);
  private pageData: PageEvent = { pageIndex: 0, pageSize: 50, length: 0 };
  private searchTerm: string = '';
  private reloadRequired: boolean = false;

  private readonly _formData = signal<TApplicationsSearchFormValue | null>(null);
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

  getApplication(id: number): Observable<TApplicationDTO | null> {
    return this.applicationService.getApplication(id);
  }

  onSearchTermChange(term: string): void {
    if (this.searchTerm === term) {
      return;
    }

    this.searchTerm = term;
    this.pageData.pageIndex = 0;
    this.searchApplications();
  }

  onFormValueChanges(value: TApplicationsSearchFormValue): void {
    this._formData.set(value);
    this.pageData.pageIndex = 0;
  }

  updatePage($event: PageEvent): void {
    this.pageData = $event;
  }

  clearFilters(): void {
    const current = this._formData();
    if (current?.showMy === false && current.showSystem === false) {
      return;
    }

    this._formData.set({
      showMy: false,
      showSystem: false,
    });
    this.pageData.pageIndex = 0;
  }

  /** Marks the applications list as outdated (e.g. app sizes changed after a version update). */
  markForReload(): void {
    this.reloadRequired = true;
  }

  /** Reloads the applications list if it was marked as outdated by markForReload(). */
  reloadIfRequired(): void {
    if (this.reloadRequired) {
      this.searchApplications();
    }
  }

  searchApplications(): void {
    this.reloadRequired = false;
    this.isLoadingApplications.set(true);
    this.settingsFacadeService.fetchStorageLimit().subscribe();

    this.applicationService
      .search(this.searchTerm)
      .pipe(
        take(1),
        finalize(() => this.isLoadingApplications.set(false)),
      )
      .subscribe({
        next: (applications) => {
          this._applications.set(applications);
        },
      });
  }
}
