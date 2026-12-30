import { computed, effect, inject, Injectable, Signal, signal, WritableSignal } from '@angular/core';
import { TOption } from 'hmdm-ui-kit';
import { catchError, of, take } from 'rxjs';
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
  readonly files = this._files.asReadonly();
  private loaded = false;
  private generation = 0;
  private lastSession: symbol | null = null;

  private readonly _filesOptions: Signal<TOption<number>[]> = computed(() =>
    this._files().map((file: TFileDTO) => ({
      viewValue: file?.url?.split('/').pop() || file.description,
      value: file.id!,
    })),
  );

  get filesOptions(): Signal<TOption<number>[]> {
    if (this.syncSession() && !this.loaded) {
      this.searchFiles();
    }
    return this._filesOptions;
  }

  constructor() {
    effect(() => {
      const previous = this.lastSession;
      const wasLoaded = this.loaded;
      const session = this.syncSession();
      if (session && session !== previous && wasLoaded) {
        this.searchFiles();
      }
    });
  }

  private syncSession(): symbol | null {
    const session = this.userStateService.session();
    if (session !== this.lastSession) {
      this.lastSession = session;
      this._files.set([]);
      this.loaded = false;
    }
    return session;
  }

  setFiles(files: TFileDTO[]): void {
    if (!this.syncSession()) return;
    ++this.generation;
    this.loaded = true;
    this._files.set(files);
  }

  getFileById(id: number): TFileDTO | undefined {
    return this._files().find((f) => f.id === id);
  }

  searchFiles(): void {
    const session = this.syncSession();
    if (!session) return;
    this.loaded = true;
    const gen = ++this.generation;
    this.fileService
      .searchFiles()
      .pipe(
        take(1),
        catchError(() => of(null)),
      )
      .subscribe((files) => {
        if (gen === this.generation && session === this.userStateService.session()) {
          const valid = Array.isArray(files);
          this.loaded = valid;
          this._files.set(valid ? files : []);
        }
      });
  }
}
