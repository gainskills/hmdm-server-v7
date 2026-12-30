import { inject } from '@angular/core';
import { AbstractControl, ValidationErrors, ValidatorFn } from '@angular/forms';
import { FilesFacadeService } from '../services/files-facade.service';

export function filenameExistsValidator(
  fileFacadeService: FilesFacadeService = inject(FilesFacadeService),
  getOriginalPath?: () => string | null | undefined,
): ValidatorFn {
  return (control: AbstractControl): ValidationErrors | null => {
    if (!control.value) {
      return null;
    }

    const originalPath = getOriginalPath?.();
    if (originalPath && control.value === originalPath) {
      return null;
    }

    return fileFacadeService.allFiles().some((file) => file.filePath === control.value)
      ? { filenameExists: true }
      : null;
  };
}
