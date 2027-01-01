import { Component, input, InputSignal, ChangeDetectionStrategy } from '@angular/core';
import { FormGroup, ReactiveFormsModule } from '@angular/forms';
import {
  DateRange,
  PersistFormDirective,
  Selector,
  TOption,
  TranslatePipe,
} from 'hmdm-ui-kit';
import { AUDIT_ACTION_OPTIONS } from '../../const/audit-action-options.const';
import { TAuditForm } from '../../types/audit-form.type';

@Component({
  selector: 'audit-form',
  templateUrl: './audit-form.html',
  styleUrl: './audit-form.scss',
  changeDetection: ChangeDetectionStrategy.Eager,
  imports: [
    ReactiveFormsModule,
    Selector,
    DateRange,
    TranslatePipe,
    PersistFormDirective,
  ],
})
export class AuditForm {
  formGroup: InputSignal<FormGroup<TAuditForm>> = input.required();
  readonly auditActionOptions: TOption<string>[] = AUDIT_ACTION_OPTIONS;
  readonly auditResultOptions: TOption<number>[] = [
    { value: 0, viewValue: 'plugin.audit.result.success' },
    { value: 1, viewValue: 'plugin.audit.result.error' },
  ];
}
