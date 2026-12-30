import { Component, inject, input, InputSignal, ChangeDetectionStrategy } from '@angular/core';
import { FormGroup, ReactiveFormsModule } from '@angular/forms';
import { Selector, TextInputComponent, TranslatePipe } from 'hmdm-ui-kit';
import { TIconForm } from '../../types/icon-form.type';
import { FilesOptionsService } from '../../../shared/services/files-options.service';

@Component({
  selector: 'core-icon-form',
  templateUrl: './icon-form.html',
  styleUrl: './icon-form.scss',
  changeDetection: ChangeDetectionStrategy.Eager,
  imports: [ReactiveFormsModule, TextInputComponent, Selector, TranslatePipe],
})
export class IconForm {
  formGroup: InputSignal<FormGroup<TIconForm>> = input.required();

  filesOptions = inject(FilesOptionsService).filesOptions;
}
