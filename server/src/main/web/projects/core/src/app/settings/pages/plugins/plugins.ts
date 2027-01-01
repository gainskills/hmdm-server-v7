import { Component, computed, inject, OnInit, signal, ChangeDetectionStrategy } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatDivider } from '@angular/material/divider';
import { TranslateService } from '@ngx-translate/core';
import { BaseComponent, LoaderDirective, TranslatePipe } from 'hmdm-ui-kit';
import { forkJoin, map, of, switchMap, take } from 'rxjs';
import { AuthService } from '../../../shared/services/auth.service';
import { PluginsStateService, TPluginDTO } from '../../../shared/services/plugins-state.service';
import { SnackBarService } from 'hmdm-ui-kit';

type TPluginItem = {
  id: number;
  identifier: string;
  label: string;
  enabled: boolean;
};

@Component({
  selector: 'core-plugins-settings',
  templateUrl: './plugins.html',
  styleUrl: './plugins.scss',
  changeDetection: ChangeDetectionStrategy.Eager,
  imports: [
    MatCardModule,
    MatButtonModule,
    MatCheckboxModule,
    MatDivider,
    TranslatePipe,
    LoaderDirective,
  ],
})
export class PluginsSettings extends BaseComponent implements OnInit {
  private readonly authService = inject(AuthService);
  private readonly pluginsStateService = inject(PluginsStateService);
  private readonly translateService = inject(TranslateService);
  private readonly snackBarService = inject(SnackBarService);

  readonly loaded = signal(false);
  readonly loading = signal(false);
  readonly saving = signal(false);
  // Save the full registration list so an absent remote keeps its customer preference.
  private readonly registrations = signal<TPluginItem[]>([]);
  readonly plugins = computed(() => {
    const remotes: TPluginDTO[] = (window as any).__DYNPLUGINS__ ?? [];
    return remotes.some(p => p.identifier === 'xtra')
      ? this.registrations()
      : this.registrations().filter(p => p.identifier !== 'xtra');
  });

  ngOnInit(): void {
    this.loadPlugins();
  }

  togglePlugin(id: number, enabled: boolean): void {
    this.registrations.update((items) =>
      items.map((item) => (item.id === id ? { ...item, enabled } : item)),
    );
  }

  onSave(): void {
    if (!this.loaded() || this.saving() || this.loading() || !this.plugins().length) {
      return;
    }

    const disabledIds = this.registrations()
      .filter((plugin) => !plugin.enabled)
      .map((plugin) => plugin.id);

    this.saving.set(true);
    this.pluginsStateService
      .saveDisabledPlugins(disabledIds)
      .pipe(
        switchMap((response) => {
          if (response?.status !== 'OK') {
            return of(false);
          }
          return this.pluginsStateService.invalidateAndRefresh().pipe(
            map((available) => {
              this.loaded.set(available !== null);
              return available !== null;
            }),
          );
        }),
        take(1),
        this.untilDestroyed(),
      )
      .subscribe({
        next: (saved) => {
          this.saving.set(false);
          if (saved) {
            this.snackBarService.success('success.plugins.disabled');
          }
        },
        error: () => {
          this.saving.set(false);
        },
      });
  }

  loadPlugins(): void {
    this.loaded.set(false);
    const user = this.authService.currentUser();
    if (!user) return;
    this.loading.set(true);
    forkJoin({
      active: this.pluginsStateService.getActivePlugins(),
      available: this.pluginsStateService.loadForUser(user.id, true),
    })
      .pipe(take(1), this.untilDestroyed())
      .subscribe({
        next: ({ active, available }) => {
          this.loading.set(false);
          if (available === null) return;
          const items = active
            .map((plugin) => ({
              id: plugin.id,
              identifier: plugin.identifier,
              label: this.resolvePluginLabel(plugin),
              enabled: available.has(plugin.identifier),
            }))
            .sort((a, b) => a.label.localeCompare(b.label));

          this.registrations.set(items);
          this.loaded.set(true);
        },
        error: () => {
          this.loading.set(false);
        },
      });
  }

  private resolvePluginLabel(plugin: TPluginDTO): string {
    if (plugin.nameLocalizationKey) {
      const translated = this.translateService.instant(plugin.nameLocalizationKey);
      if (translated && translated !== plugin.nameLocalizationKey) {
        return translated;
      }
    }
    return plugin.name || plugin.identifier;
  }
}
