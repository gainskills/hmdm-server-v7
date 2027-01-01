import { inject, Injectable, linkedSignal, signal } from '@angular/core';
import { finalize, Subscription, take } from 'rxjs';
import { FileService } from '../../entity/file/services/file.service';
import { TFileDTO } from '../../entity/file/types/file-dto.type';
import { FilesOptionsService } from '../../shared/services/files-options.service';
import { SettingsFacadeService } from '../../shared/services/settings-facade.service';
import { UserStateService } from '../../shared/services/user-state.service';

@Injectable({ providedIn: 'root' })
export class FilesFacadeService {
  private readonly fileService = inject(FileService);
  private readonly options = inject(FilesOptionsService);
  private readonly settings = inject(SettingsFacadeService);
  private readonly session = inject(UserStateService).session;
  private readonly searchTerm = linkedSignal({ source: this.session, computation: () => '' });
  private request?: Subscription;

  readonly isLoadingFiles = signal(false);
  readonly files = linkedSignal({ source: this.session, computation: (): TFileDTO[] => [] });
  readonly allFiles = this.options.files;

  searchFiles(term?: string): void {
    this.request?.unsubscribe();
    const session = this.session();
    if (!session) return;
    if (term !== undefined) {
      this.searchTerm.set(term);
    } else if (this.searchTerm()) {
      // A mutation under a filter also changes the complete list used by file dialogs.
      this.options.searchFiles();
    }
    const currentTerm = this.searchTerm();
    if (!currentTerm) this.files.set([]);
    this.isLoadingFiles.set(true);
    this.settings.fetchStorageLimit().subscribe();
    this.request = this.fileService.searchFiles(currentTerm)
      .pipe(take(1), finalize(() => this.isLoadingFiles.set(false)))
      .subscribe({
        next: (files) => {
          if (session !== this.session()) return;
          this.files.set(files ?? []);
          if (!currentTerm && files) this.options.setFiles(files);
        },
        error: () => {},
      });
  }
}
