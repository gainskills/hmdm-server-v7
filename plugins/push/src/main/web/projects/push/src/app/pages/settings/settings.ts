import { Component, inject, signal, ChangeDetectionStrategy } from '@angular/core';
import { ReactiveFormsModule, FormControl, Validators } from '@angular/forms';
import {
  ConfirmDialog,
  MatCardModule,
  MatDialog,
  TextInputComponent,
  TranslatePipe,
  MatButtonModule,
  SnackBarService,
} from 'hmdm-ui-kit';
import { filter, finalize, switchMap, take } from 'rxjs';
import { SettingsFacadeService } from '../../services/settings-facade.service';

@Component({
  selector: 'push-settings',
  templateUrl: './settings.html',
  styleUrl: './settings.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatCardModule, TextInputComponent, TranslatePipe, ReactiveFormsModule, MatButtonModule],
})
export class Settings {
  private readonly settingsFacadeService: SettingsFacadeService = inject(SettingsFacadeService);
  private readonly snackBarService: SnackBarService = inject(SnackBarService);
  private readonly dialog = inject(MatDialog);

  purgeControl = new FormControl(7, {
    nonNullable: true,
    validators: [Validators.required, Validators.min(1)],
  });
  isSaving = signal(false);

  onPurge(): void {
    this.purgeControl.markAsTouched();
    if (this.purgeControl.invalid || this.isSaving()) {
      return;
    }

    const days = Number(this.purgeControl.value);
    this.dialog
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
        switchMap(() => {
          this.isSaving.set(true);
          return this.settingsFacadeService.purgeMessages(days).pipe(
            take(1),
            finalize(() => this.isSaving.set(false)),
          );
        }),
      )
      .subscribe((ok) => {
        if (ok) {
          this.snackBarService.success('success.operation.completed');
        }
      });
  }
}
