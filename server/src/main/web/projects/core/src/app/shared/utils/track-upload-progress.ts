import { WritableSignal } from '@angular/core';
import { filter, finalize, Observable, tap } from 'rxjs';
import { TUploadStatus } from '../types/upload-status.type';

// Feeds percent events of an upload stream into the status/progress signals and passes on only the result.
// The caller sets 'uploading' before subscribing and 'success' / 'error' in its subscriber.
export function trackUploadProgress<T>(
  status: WritableSignal<TUploadStatus>,
  progress: WritableSignal<number | null>,
): (source: Observable<number | T>) => Observable<T> {
  return (source) =>
    source.pipe(
      tap((event) => {
        if (typeof event !== 'number') {
          return;
        }

        progress.set(event);

        // File is sent; the server is still parsing it
        if (event >= 100) {
          status.set('processing');
        }
      }),
      filter((event): event is T => typeof event !== 'number'),
      finalize(() => {
        progress.set(null);
        // Aborted or completed without a result: hide the indicator
        if (status() === 'uploading' || status() === 'processing') {
          status.set('idle');
        }
      }),
    );
}
