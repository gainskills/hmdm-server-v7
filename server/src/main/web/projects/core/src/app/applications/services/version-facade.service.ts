import { inject, Injectable, linkedSignal, Signal } from '@angular/core';
import { Observable, Subscription, take } from 'rxjs';
import { ApplicationService } from '../../entity/application/services/application.service';
import { TApplicationDTO } from '../../entity/application/types/application-dto.type';
import { TVersionDTO } from '../../entity/application/types/version-dto.type';
import { SettingsFacadeService } from '../../shared/services/settings-facade.service';
import { UserStateService } from '../../shared/services/user-state.service';

@Injectable({ providedIn: 'root' })
export class VersionFacadeService {
  private readonly applicationService: ApplicationService = inject(ApplicationService);
  private readonly settingsFacadeService = inject(SettingsFacadeService);
  private readonly session = inject(UserStateService).session;
  private request?: Subscription;

  private readonly _versions = linkedSignal({
    source: this.session,
    computation: (): TVersionDTO[] => [],
  });
  private readonly lastId = linkedSignal({ source: this.session, computation: () => -1 });

  versions: Signal<TVersionDTO[]> = this._versions.asReadonly();

  getApplication(id: number): Observable<TApplicationDTO | null> {
    return this.applicationService.getApplication(id);
  }

  initApplicationId(applicationId: number): void {
    const session = this.session();
    if (!session || applicationId < 0) return;
    this.request?.unsubscribe();
    this.lastId.set(applicationId);
    this.settingsFacadeService.fetchStorageLimit().subscribe();

    this.request = this.applicationService
      .getVersionsByApplicationId(applicationId)
      .pipe(take(1))
      .subscribe({
        next: (versions) => {
          if (session === this.session()) {
            this._versions.set(versions ?? []);
          }
        },
        error: () => {},
      });
  }

  initLast(): void {
    this.initApplicationId(this.lastId());
  }
}
