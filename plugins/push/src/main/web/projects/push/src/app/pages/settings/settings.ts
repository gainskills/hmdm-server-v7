import { DOCUMENT, Component, computed, DestroyRef, effect, inject, signal, untracked, ChangeDetectionStrategy } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ReactiveFormsModule, FormControl, FormGroup } from '@angular/forms';
import {
  ConfirmDialog,
  MatCardModule,
  MatDialog,
  TextInputComponent,
  TranslatePipe,
  MatButtonModule,
  SnackBarService,
  MatCheckboxModule,
  PLUGIN_IDENTITY,
} from 'hmdm-ui-kit';
import { filter, finalize, Subscription, switchMap, take } from 'rxjs';
import { SettingsFacadeService } from '../../services/settings-facade.service';

function validDays(value: unknown): boolean {
  const days = Number(value);
  return Number.isInteger(days) && days > 0 && days <= 2147483647;
}

@Component({
  selector: 'push-settings',
  templateUrl: './settings.html',
  styleUrl: './settings.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  providers: [SettingsFacadeService],
  imports: [MatCardModule, TextInputComponent, TranslatePipe, ReactiveFormsModule, MatButtonModule, MatCheckboxModule],
})
export class Settings {
  private readonly settingsFacadeService: SettingsFacadeService = inject(SettingsFacadeService);
  private readonly snackBarService: SnackBarService = inject(SnackBarService);
  private readonly document = inject(DOCUMENT);
  private readonly dialog = inject(MatDialog);
  private readonly identity = inject(PLUGIN_IDENTITY, { optional: true });
  private readonly destroyRef = inject(DestroyRef);
  private load?: Subscription;
  private saveRequest?: Subscription;
  private cleanupRequest?: Subscription;
  private ownsSettings: () => boolean = () => false;

  readonly canConfigure = computed(() => !!this.identity?.current()?.unrestrictedDevices
    && !!this.identity?.hasPermission('plugin_push_delete'));
  readonly canDelete = computed(() => !!this.identity?.current() && !!this.identity?.hasPermission('plugin_push_delete'));
  readonly isLoading = signal(false);
  readonly isLoaded = signal(false);
  readonly isSavingPolicy = signal(false);
  readonly formGroup = new FormGroup({
    autoCleanup: new FormControl(false, { nonNullable: true }),
    retentionDays: new FormControl<number | string | null>(null),
  }, { validators: (group) => {
    const { autoCleanup, retentionDays } = group.value;
    // The UI-kit number input emits strings; null/blank convert to 0 and fail the positive-day check.
    return autoCleanup && !validDays(retentionDays)
      ? { retentionDays: true } : null;
  } });

  constructor() {
    this.formGroup.disable();
    effect((onCleanup) => {
      const session = this.identity?.session();
      untracked(() => {
        this.isLoaded.set(false);
        this.formGroup.disable();
        this.formGroup.reset({ autoCleanup: false, retentionDays: null });
        if (session) this.fetchSettings();
      });
      onCleanup(() => {
        this.load?.unsubscribe();
        this.saveRequest?.unsubscribe();
        this.cleanupRequest?.unsubscribe();
      });
    });
  }

  fetchSettings(retry = false): void {
    this.load?.unsubscribe();
    this.formGroup.disable();
    this.isLoaded.set(false);
    const owns = this.identity?.captureIdentity();
    if (!owns?.()) {
      // Only the host can restore identity after a failed session refresh.
      if (retry) this.document.defaultView?.location.reload();
      return;
    }
    this.ownsSettings = owns;
    this.isLoading.set(true);
    this.load = this.settingsFacadeService.fetchSettings().pipe(take(1), takeUntilDestroyed(this.destroyRef),
      finalize(() => this.isLoading.set(false))).subscribe({ next: (res) => {
        if (!owns() || res?.status !== 'OK' || !res.data) return;
        this.formGroup.reset(res.data);
        if (this.canConfigure()) this.formGroup.enable();
        this.isLoaded.set(true);
      }, error: () => {} });
  }

  onSave(): void {
    if (!this.ownsSettings()) {
      this.isLoaded.set(false);
      this.formGroup.disable();
      return;
    }
    this.formGroup.markAllAsTouched();
    const value = this.formGroup.getRawValue();
    if (!this.canConfigure() || !this.isLoaded() || this.isSavingPolicy()
      || this.formGroup.invalid) return;
    const owns = this.identity!.captureIdentity();
    if (!owns()) return;
    const retentionDays = validDays(value.retentionDays) ? Number(value.retentionDays) : null;
    this.isSavingPolicy.set(true);
    this.saveRequest = this.settingsFacadeService.saveSettings({ ...value, retentionDays }).pipe(take(1), takeUntilDestroyed(this.destroyRef),
      finalize(() => this.isSavingPolicy.set(false))).subscribe({ next: (res) => {
        if (owns() && res?.status === 'OK') this.snackBarService.success('plugin.push.settings.saved');
      }, error: () => {} });
  }


  purgeControl = new FormControl<number | string>(7, {
    nonNullable: true,
    validators: control => validDays(control.value) ? null : { retentionDays: true },
  });
  isSaving = signal(false);

  onPurge(): void {
    if (!this.ownsSettings()) {
      this.isLoaded.set(false);
      this.formGroup.disable();
      return;
    }
    this.purgeControl.markAsTouched();
    const days = Number(this.purgeControl.value);
    if (!this.canDelete() || !this.isLoaded() || this.purgeControl.invalid || this.isSaving()) {
      return;
    }

    const owns = this.identity!.captureIdentity();
    this.isSaving.set(true);
    this.cleanupRequest = this.dialog
      .open(ConfirmDialog, {
        data: {
          title: 'plugin.push.settings.message.purge.button',
          message: 'plugin.push.settings.message.purge.confirm',
          params: { days },
          confirmButtonText: 'plugin.push.settings.message.purge.button',
          cancelButtonText: 'button.cancel',
        },
      })
      .afterClosed()
      .pipe(
        take(1),
        filter(Boolean),
        filter(() => owns()),
        switchMap(() => {
          return this.settingsFacadeService.purgeMessages(days).pipe(
            take(1),
          );
        }),
        takeUntilDestroyed(this.destroyRef),
        finalize(() => this.isSaving.set(false)),
      )
      .subscribe({ next: (res) => {
        if (!owns()) return;
        if (res?.status === 'OK' && res.data) {
          const params = { count: res.data.deletedCount };
          if (res.data.limitReached) this.snackBarService.warning('plugin.push.settings.cleanup.limit', params);
          else this.snackBarService.success('plugin.push.settings.cleanup.count', params);
        } else if (res?.data?.partialProgress) {
          this.snackBarService.warning('plugin.push.settings.cleanup.partial', { count: res.data.deletedCount });
        }
      }, error: () => {} });
  }
}
