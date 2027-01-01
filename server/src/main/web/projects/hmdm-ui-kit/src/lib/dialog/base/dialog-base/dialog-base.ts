import { Component, inject, signal, ChangeDetectionStrategy } from '@angular/core';
import { MatDialog, MatDialogRef } from '@angular/material/dialog';
import { finalize, Observable, take } from 'rxjs';
import type { THttpResponse } from '../../../shared/types/http-response.type';
import { BaseComponent } from '../../../shared/base/component';
import { ConfirmDialog } from '../../components/confirm-dialog/confirm-dialog';

@Component({
  selector: 'hmdm-dialog-base',
  changeDetection: ChangeDetectionStrategy.Eager,
  template: '', // Abstract base class does not have a template
})
export abstract class DialogBase extends BaseComponent {
  protected readonly dialog: MatDialog = inject(MatDialog);
  protected readonly dialogRef: MatDialogRef<DialogBase> = inject(MatDialogRef<DialogBase>);

  onCancel(): void {
    if (this.savePending()) return;
    if (this.requireConfirmation()) {
      this.dialog
        .open(ConfirmDialog)
        .afterClosed()
        .pipe(take(1))
        .subscribe((result) => {
          if (result) {
            this.closeDialog();
          }
        });
      return;
    }

    this.closeDialog();
  }

  // Override this method in derived classes to require confirmation on cancel
  requireConfirmation(): boolean {
    return false;
  }

  abstract onSave(): void;

  readonly savePending = signal(false);

  protected submitAndClose(request: Observable<THttpResponse<unknown>>): void {
    if (this.savePending()) return;
    this.savePending.set(true);
    const previousDisableClose = this.dialogRef.disableClose;
    this.dialogRef.disableClose = true;
    request.pipe(take(1), this.untilDestroyed(), finalize(() => {
      this.savePending.set(false);
      this.dialogRef.disableClose = previousDisableClose;
    })).subscribe({
      next: response => {
        if (response?.status === 'OK') this.dialogRef.close(true);
      },
      // The response interceptor reports the failure. Keep the draft for correction.
      error: () => {},
    });
  }

  private closeDialog(): void {
    this.dialogRef.close();
  }
}
