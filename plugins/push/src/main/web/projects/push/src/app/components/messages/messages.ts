import {
  Component,
  inject,
  OnInit,
  signal,
  ViewChild,
  WritableSignal,
  ChangeDetectionStrategy,
} from '@angular/core';
import { FormControl } from '@angular/forms';
import { ActivatedRoute } from '@angular/router';
import {
  BaseComponent,
  LoaderDirective,
  MatButtonModule,
  MatCardModule,
  MatDivider,
  MatIconModule,
  MatTabsModule,
  PersistFormDirective,
  SearchContainer,
  TranslatePipe,
} from 'hmdm-ui-kit';
import { debounce, distinctUntilChanged, merge, of, startWith, Subject, tap, timer } from 'rxjs';
import { SearchMessagesFormConfig } from '../../config/search-messages-form.config';
import { PushDialogService } from '../../services/push-dialog.service';
import { PushFacadeService } from '../../services/push-facade.service';
import { MessagesTable } from '../messages-table/messages-table';
import { SearchForm } from '../search-form/search-form';

@Component({
  selector: 'push-messages',
  templateUrl: './messages.html',
  styleUrl: './messages.scss',
  changeDetection: ChangeDetectionStrategy.Eager,
  providers: [PushFacadeService, PushDialogService],
  imports: [
    MatTabsModule,
    TranslatePipe,
    MatCardModule,
    LoaderDirective,
    SearchContainer,
    PersistFormDirective,
    MatDivider,
    MatIconModule,
    MessagesTable,
    SearchForm,
    MatButtonModule,
  ],
})
export class Messages extends BaseComponent implements OnInit {
  @ViewChild('table') table!: MessagesTable;

  private readonly pushFacadeService = inject(PushFacadeService);
  private readonly pushDialogService = inject(PushDialogService);
  private readonly searchMessagesFormConfig = inject(SearchMessagesFormConfig);
  private readonly activatedRoute = inject(ActivatedRoute);

  tableSearchControl: FormControl<string> = new FormControl('', { nonNullable: true });
  isLoadingMessages = this.pushFacadeService.isLoadingMessages;
  formGroup = this.searchMessagesFormConfig.getFormGroup();
  activeFiltersCount: WritableSignal<number> = signal(0);
  readonly searchNow = new Subject<void>();

  ngOnInit(): void {
    if (this.activatedRoute.snapshot.queryParams['deviceNumber']) {
      const value = this.activatedRoute.snapshot.queryParams['deviceNumber'];

      timer(0)
        .pipe(this.untilDestroyed())
        .subscribe(() => {
          this.formGroup.patchValue({
            deviceFilter: value,
          });
        });
    }

    merge(this.formGroup.valueChanges, this.tableSearchControl.valueChanges.pipe(distinctUntilChanged()), this.searchNow)
      .pipe(
        startWith(null),
        tap(() => {
          let cnt = 0;

          if (
            this.formGroup.controls.dateRange.value?.start ||
            this.formGroup.controls.dateRange.value?.end
          ) {
            cnt++;
          }
          if (this.formGroup.controls.deviceFilter.value) {
            cnt++;
          }

          this.activeFiltersCount.set(cnt);
        }),
        debounce(change => change === undefined ? of(0) : timer(300)),
        this.untilDestroyed(),
      )
      .subscribe(() => {
        this.table?.resetPagination();
        this.pushFacadeService.setFilters(this.formGroup.getRawValue(), this.tableSearchControl.value);
      });
  }

  refresh(): void {
    this.pushFacadeService.searchMessages();
  }

  onNewMessageClick(): void {
    this.pushDialogService.openNewMessageDialog();
  }
}
