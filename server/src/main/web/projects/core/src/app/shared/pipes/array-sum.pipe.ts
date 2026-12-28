import { Pipe, PipeTransform } from '@angular/core';

@Pipe({
  name: 'arraySum',
})
export class ArraySumPipe implements PipeTransform {
  transform(value: number[]): number {
    if (!value || !Array.isArray(value)) {
      return 0;
    }
    return value.reduce((acc, curr) => acc + curr, 0);
  }
}
