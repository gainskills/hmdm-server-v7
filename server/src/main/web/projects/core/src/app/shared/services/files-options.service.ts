import { computed, effect, inject, Injectable, Signal, signal, WritableSignal } from '@angular/core';
import { TOption } from 'hmdm-ui-kit';
import { take } from 'rxjs';
import { FileService } from '../../entity/file/services/file.service';
import { TFileDTO } from '../../entity/file/types/file-dto.type';
import { UserStateService } from './user-state.service';

@Injectable({
  providedIn: 'root',
})
export class FilesOptionsService {
  private readonly fileService: FileService = inject(FileService);
  private readonly userStateService = inject(UserStateService);
  private _files: WritableSignal<TFileDTO[]> = signal<TFileDTO[]>([]);
  private loaded = false;
  private generation = 0;
  private lastUserKey: string | null = null;

  private readonly _filesOptions: Signal<TOption<number>[]> = computed(() =>
    this._files().map((file: TFileDTO) => ({
      viewValue: file?.url?.split('/').pop() || file.description,
      value: file.id!,
    })),
  );

  get filesOptions(): Signal<TOption<number>[]> {
    if (!this.loaded && this.userStateService.currentUser()) {
      this.searchFiles();
    }
    return this._filesOptions;
  }

  constructor() {
    effect(() => {
      const user = this.userStateService.currentUser();
      const userKey = user ? `${user.customerId}:${user.id}` : null;
      if (userKey === this.lastUserKey) {
        return;
      }
      const wasLoaded = this.loaded;
      this.lastUserKey = userKey;
      this.generation++;
      this.loaded = false;
      this._files.set([]);
      if (userKey && wasLoaded) {
        this.searchFiles();
      }
    });
  }

  getFileById(id: number): TFileDTO | undefined {
    return this._files().find((f) => f.id === id);
  }

  searchFiles(): void {
    this.loaded = true;
    const gen = this.generation;
    this.fileService
      .searchFiles()
      .pipe(take(1))
      .subscribe({
        next: (files: TFileDTO[]) => {
          if (gen === this.generation) {
            this._files.set(files);
          }
        },
      });
  }
}
