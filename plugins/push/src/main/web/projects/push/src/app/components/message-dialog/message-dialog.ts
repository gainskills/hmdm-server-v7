import { Component, inject, ChangeDetectionStrategy } from '@angular/core';
import { DialogBase, DialogCommonButtons, DialogTemplate, TranslatePipe } from 'hmdm-ui-kit';
import { MessageFormConfig } from '../../config/message-form.config';
import { PushService } from '../../services/push.service';
import { toRequestMessageType } from '../../utils/message-type.util';
import { MessageForm } from '../message-form/message-form';

@Component({
  selector: 'push-message-dialog',
  templateUrl: './message-dialog.html',
  styleUrl: './message-dialog.scss',
  changeDetection: ChangeDetectionStrategy.Eager,
  imports: [DialogTemplate, DialogCommonButtons, MessageForm, TranslatePipe],
})
export class MessageDialog extends DialogBase {
  private readonly push = inject(PushService);
  private readonly messageFormConfig = inject(MessageFormConfig);

  formGroup = this.messageFormConfig.getFormGroup();

  override onSave(): void {
    if (this.formGroup.invalid) {
      this.formGroup.markAllAsTouched();
      return;
    }

    const { customMessageType, ...value } = this.formGroup.getRawValue();

    this.submitAndClose(this.push.pushMessage({
      ...value,
      messageType: toRequestMessageType({ ...value, customMessageType }),
    }));
  }
}
