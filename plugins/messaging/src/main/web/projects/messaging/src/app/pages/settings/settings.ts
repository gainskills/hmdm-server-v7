import { Component, inject, signal, ChangeDetectionStrategy } from '@angular/core';
import { FormControl, ReactiveFormsModule, Validators } from '@angular/forms';
import {
  MatButtonModule,
  MatCardModule,
  SnackBarService,
  TextInputComponent,
  TranslatePipe,
} from 'hmdm-ui-kit';
import { finalize, take } from 'rxjs';
import { MessagesService } from '../../services/messages.service';

@Component({
  selector: 'app-settings',
  templateUrl: './settings.html',
  styleUrl: './settings.scss',
  changeDetection: ChangeDetectionStrategy.Eager,
  imports: [MatCardModule, TextInputComponent, TranslatePipe, ReactiveFormsModule, MatButtonModule],
})
export class Settings {
  private readonly messagesService: MessagesService = inject(MessagesService);
  private readonly snackBarService: SnackBarService = inject(SnackBarService);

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
    this.isSaving.set(true);
    this.messagesService
      .purgeMessages(days)
      .pipe(
        take(1),
        finalize(() => this.isSaving.set(false)),
      )
      .subscribe((ok) => {
        if (ok) {
          this.snackBarService.success('success.operation.completed');
        }
      });
  }
}
