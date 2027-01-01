import { Component, inject, signal, ChangeDetectionStrategy } from '@angular/core';
import { FormControl, ReactiveFormsModule, Validators } from '@angular/forms';
import {
  ConfirmDialog,
  MatButtonModule,
  MatCardModule,
  MatDialog,
  SnackBarService,
  TextInputComponent,
  TranslatePipe,
} from 'hmdm-ui-kit';
import { filter, finalize, switchMap, take } from 'rxjs';
import { MessagesService } from '../../services/messages.service';

@Component({
  selector: 'app-settings',
  templateUrl: './settings.html',
  styleUrl: './settings.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatCardModule, TextInputComponent, TranslatePipe, ReactiveFormsModule, MatButtonModule],
})
export class Settings {
  private readonly messagesService: MessagesService = inject(MessagesService);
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
          title: 'plugin.messaging.settings.message.purge.button',
          message: 'plugin.messaging.settings.message.purge.confirm',
          params: { days },
          confirmButtonText: 'plugin.messaging.settings.message.purge.button',
          cancelButtonText: 'button.cancel',
        },
      })
      .afterClosed()
      .pipe(
        take(1),
        filter(Boolean),
        switchMap(() => {
          this.isSaving.set(true);
          return this.messagesService.purgeMessages(days).pipe(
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
