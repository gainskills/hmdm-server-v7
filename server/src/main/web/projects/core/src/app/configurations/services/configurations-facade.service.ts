import { computed, inject, Injectable, linkedSignal, Signal } from '@angular/core';
import { Subscription, take } from 'rxjs';
import { ConfigurationService } from '../../entity/configuration/services/configuration.service';
import { TConfigurationDTO } from '../../entity/configuration/types/configuration-dto.type';
import { ConfigurationService as SharedConfigurationService } from '../../shared/services/configuration.service';
import { UserStateService } from '../../shared/services/user-state.service';
import { TConfigurationCopyFormValue } from '../types/configuration-copy-form.type';

@Injectable({
  providedIn: 'root',
})
export class ConfigurationsFacadeService {
  private readonly configurationsService = inject(ConfigurationService);
  private readonly sharedConfigurationService = inject(SharedConfigurationService);
  private readonly session = inject(UserStateService).session;
  private request?: Subscription;

  private readonly _configurations = linkedSignal({
    source: this.session,
    computation: (): TConfigurationDTO[] => [],
  });
  private readonly term = linkedSignal({ source: this.session, computation: () => '' });

  configurations: Signal<TConfigurationDTO[]> = this._configurations.asReadonly();
  tableData: Signal<TConfigurationDTO[]> = computed(() => {
    const term = this.term();
    return this._configurations().filter((config) => config.name.toLowerCase().includes(term));
  });

  setSearchTerm(term: string): void {
    this.term.set(term.toLowerCase());
  }

  searchConfigurations(): void {
    const session = this.session();
    if (!session) return;
    this.request?.unsubscribe();
    this.request = this.configurationsService
      .searchConfigurations('')
      .pipe(take(1))
      .subscribe({
        next: (configurations) => {
          if (session === this.session()) {
            this._configurations.set(configurations ?? []);
          }
        },
        error: () => {},
      });
  }

  deleteConfiguration(id: number): void {
    this.configurationsService
      .deleteConfiguration(id)
      .pipe(take(1))
      .subscribe({
        next: () => {
          this.searchConfigurations();
          this.sharedConfigurationService.fetchAll();
        },
        error: () => {},
      });
  }

  copyConfiguration(id: number, value: TConfigurationCopyFormValue): void {
    this.configurationsService
      .copyConfiguration(id, value)
      .pipe(take(1))
      .subscribe({
        next: () => {
          this.searchConfigurations();
          this.sharedConfigurationService.fetchAll();
        },
        error: () => {},
      });
  }
}
