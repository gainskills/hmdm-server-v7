import { inject, Injectable, signal } from '@angular/core';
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
  private searchTerm = '';
  private request?: Subscription;

  readonly isLoadingFiles = signal(false);
  readonly files = signal<TFileDTO[]>([]);
  readonly allFiles = this.options.files;

  searchFiles(term?: string): void {
    this.request?.unsubscribe();
    const session = this.session();
    if (term !== undefined) {
      this.searchTerm = term;
    } else if (this.searchTerm) {
      // A mutation under a filter also changes the complete list used by file dialogs.
      this.options.searchFiles();
    }
    if (!this.searchTerm) this.files.set([]);
    this.isLoadingFiles.set(true);
    this.settings.fetchStorageLimit().subscribe();
    this.request = this.fileService.searchFiles(this.searchTerm)
      .pipe(take(1), finalize(() => this.isLoadingFiles.set(false)))
      .subscribe((files) => {
        if (session !== this.session()) return;
        this.files.set(files ?? []);
        if (!this.searchTerm && files) this.options.setFiles(files);
      });
  }
}
