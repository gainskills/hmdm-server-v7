import { inject, Injectable } from '@angular/core';
import { FormGroup, NonNullableFormBuilder } from '@angular/forms';
import { FilesFacadeService } from '../services/files-facade.service';
import { TFilesForm } from '../types/files-form.type';
import { filenameExistsValidator } from '../validators/filename-exists.validator';

@Injectable({ providedIn: 'root' })
export class FilesFormConfig {
  private fb: NonNullableFormBuilder = inject(NonNullableFormBuilder);
  private filesFacadeService = inject(FilesFacadeService);

  getFormGroup(getOriginalPath?: () => string | null | undefined): FormGroup<TFilesForm> {
    return this.fb.group<TFilesForm>({
      description: this.fb.control(''),
      external: this.fb.control(false),
      externalUrl: this.fb.control(''),
      file: this.fb.control<File | undefined>(undefined),
      filePath: this.fb.control('', {
        validators: [filenameExistsValidator(this.filesFacadeService, getOriginalPath)],
      }),
      devicePath: this.fb.control(''),
      replaceVariables: this.fb.control(false),
    });
  }
}
