import { computed, inject, Injectable, linkedSignal, Signal, signal, WritableSignal } from '@angular/core';
import { finalize, Subscription, take } from 'rxjs';
import { TOption } from 'hmdm-ui-kit';
import { IconService } from '../../entity/icon/services/icon.service';
import { TCreateIconRequest } from '../../entity/icon/types/create-icon-request.type';
import { TIconDto } from '../../entity/icon/types/icon-dto.type';
import { UserStateService } from '../../shared/services/user-state.service';

@Injectable({
  providedIn: 'root',
})
export class IconFacadeService {
  private readonly iconService: IconService = inject(IconService);
  private readonly session = inject(UserStateService).session;
  private request?: Subscription;
  private readonly _icons = linkedSignal({ source: this.session, computation: (): TIconDto[] => [] });
  private readonly _allIcons = linkedSignal({ source: this.session, computation: (): TIconDto[] => [] });
  private readonly _isLoading: WritableSignal<boolean> = signal<boolean>(false);
  private readonly searchTerm = linkedSignal({ source: this.session, computation: () => '' });

  icons: Signal<TIconDto[]> = this._icons.asReadonly();
  iconsOptions: Signal<TOption<number>[]> = computed(() =>
    this._allIcons().map((icon) => ({
      viewValue: icon.name,
      value: icon.id,
    })),
  );
  isLoading: Signal<boolean> = this._isLoading.asReadonly();

  constructor() {
    this.searchIcons(true);
  }

  changeTerm(term: string): void {
    this.searchTerm.set(term);
    this.searchIcons();
  }

  createIcon(data: TCreateIconRequest): void {
    this.iconService
      .createIcon(data)
      .pipe(take(1))
      .subscribe({
        next: () => {
          this.searchIcons();
          this.updateAllIcons();
        },
        error: () => {},
      });
  }

  updateIcon(data: TIconDto): void {
    this.iconService
      .updateIcon(data)
      .pipe(take(1))
      .subscribe({
        next: () => {
          this.searchIcons();
          this.updateAllIcons();
        },
        error: () => {},
      });
  }

  deleteIcon(iconId: number): void {
    this.iconService
      .deleteIcon(iconId)
      .pipe(take(1))
      .subscribe({
        next: () => {
          this.searchIcons();
          this.updateAllIcons();
        },
        error: () => {},
      });
  }

  updateAllIcons(): void {
    const session = this.session();
    if (!session) return;
    this.iconService
      .searchIcons()
      .pipe(take(1))
      .subscribe({
        next: (icons) => {
          if (session === this.session()) {
            this._allIcons.set(icons ?? []);
          }
        },
        error: () => {},
      });
  }

  private searchIcons(initial: boolean = false): void {
    const session = this.session();
    if (!session) return;
    this.request?.unsubscribe();
    this._isLoading.set(true);

    this.request = this.iconService
      .searchIcons(this.searchTerm())
      .pipe(
        take(1),
        finalize(() => this._isLoading.set(false)),
      )
      .subscribe({
        next: (icons) => {
          if (session !== this.session()) return;
          this._icons.set(icons ?? []);

          if (initial) {
            this._allIcons.set(icons ?? []);
          }
        },
        error: () => {},
      });
  }
}
