import { Component, inject, signal, OnInit, ChangeDetectionStrategy } from '@angular/core';
import { DialogBase, DialogCommonButtons, DialogTemplate, MAT_DIALOG_DATA } from 'hmdm-ui-kit';
import { finalize } from 'rxjs';
import { TasksService } from '../../services/tasks.service';
import { TaskFormConfig } from '../../config/task-form.config';
import { toFormMessageType, toRequestMessageType } from '../../utils/message-type.util';
import { TaskForm } from '../task-form/task-form';

@Component({
  selector: 'push-task-dialog',
  templateUrl: './task-dialog.html',
  styleUrl: './task-dialog.scss',
  changeDetection: ChangeDetectionStrategy.Eager,
  imports: [DialogTemplate, DialogCommonButtons, TaskForm],
})
export class TaskDialog extends DialogBase implements OnInit {
  private readonly taskFormConfig = inject(TaskFormConfig);
  private readonly data = inject(MAT_DIALOG_DATA);

  private readonly tasks = inject(TasksService);
  readonly saving = signal(false);
  formGroup = this.taskFormConfig.getFormGroup();

  ngOnInit(): void {
    if (this.data) {
      this.formGroup.patchValue(
        { ...this.data, ...toFormMessageType(this.data.messageType) },
        { emitEvent: false },
      );
    }
  }

  override onSave(): void {
    if (this.saving()) return;
    if (this.formGroup.invalid) {
      this.formGroup.markAllAsTouched();
      return;
    }

    const { customMessageType, ...value } = this.formGroup.getRawValue();

    this.saving.set(true);
    this.tasks
      .save({
        ...value,
        id: this.data?.id,
        messageType: toRequestMessageType({ ...value, customMessageType }),
      })
      .pipe(finalize(() => this.saving.set(false)))
      .subscribe({
        next: (response) => {
          if (response.status === 'OK') this.dialogRef.close(true);
        },
        // The shell interceptor displays the failure. Keep the inputs available for correction.
        error: () => {},
      });
  }
}
