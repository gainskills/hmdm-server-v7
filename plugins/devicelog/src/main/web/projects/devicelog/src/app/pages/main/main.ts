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
  MatDividerModule,
  MatIconModule,
  MatProgressSpinner,
  PersistFormDirective,
  SearchContainer,
  TranslatePipe,
} from 'hmdm-ui-kit';
import { debounce, distinctUntilChanged, EMPTY, fromEvent, interval, merge, of, startWith, Subject, switchMap, tap, timer } from 'rxjs';
import { LogsTable } from '../../components/logs-table/logs-table';
import { LogsSearchForm } from '../../components/search-form/search-form';
import { SearchMessagesFormConfig } from '../../config/search-logs-form.config';
import { LogsFacadeService } from '../../services/logs-facade.service';

@Component({
  selector: 'logs-messaging',
  templateUrl: './main.html',
  styleUrl: './main.scss',
  changeDetection: ChangeDetectionStrategy.Eager,
  providers: [LogsFacadeService],
  imports: [
    MatCardModule,
    LoaderDirective,
    SearchContainer,
    TranslatePipe,
    MatDividerModule,
    MatIconModule,
    LogsTable,
    MatButtonModule,
    PersistFormDirective,
    LogsSearchForm,
    MatProgressSpinner,
  ],
})
export class Main extends BaseComponent implements OnInit {
  @ViewChild('table') table!: LogsTable;

  private readonly logsFacadeService = inject(LogsFacadeService);
  private readonly searchMessagesFormConfig = inject(SearchMessagesFormConfig);
  private readonly activatedRoute = inject(ActivatedRoute);

  tableSearchControl: FormControl<string> = new FormControl('', { nonNullable: true });
  isLoadingMessages = this.logsFacadeService.isLoadingMessages;
  isUpdatingSilently = this.logsFacadeService.isUpdatingSilently;
  formGroup = this.searchMessagesFormConfig.getFormGroup();
  activeFiltersCount: WritableSignal<number> = signal(0);

  readonly searchNow = new Subject<void>();

  ngOnInit(): void {
    if (this.activatedRoute.snapshot.queryParams['deviceNumber']) {
      const value = this.activatedRoute.snapshot.queryParams['deviceNumber'];

      timer(0).pipe(this.untilDestroyed()).subscribe(() => this.formGroup.patchValue({ deviceFilter: value }));
    }

    fromEvent(document, 'visibilitychange')
      .pipe(
        startWith(null),
        switchMap(() => document.hidden ? EMPTY : interval(60_000)),
        this.untilDestroyed(),
      )
      .subscribe(() => this.logsFacadeService.searchLogs(true));

    merge(
      this.formGroup.valueChanges,
      this.tableSearchControl.valueChanges.pipe(distinctUntilChanged()),
      this.searchNow,
    )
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
          if (this.formGroup.controls.severity.value > 0) {
            cnt++;
          }
          if (this.formGroup.controls.deviceFilter.value) {
            cnt++;
          }
          if (this.formGroup.controls.applicationFilter.value) {
            cnt++;
          }

          this.activeFiltersCount.set(cnt);
        }),
        debounce(change => change === undefined ? of(0) : timer(300)),
        this.untilDestroyed(),
      )
      .subscribe(() => {
        this.table?.resetPagination();
        this.logsFacadeService.setFilters(this.formGroup.getRawValue(), this.tableSearchControl.value);
      });
  }

  onExportClick(): void {
    this.logsFacadeService.exportLogs();
  }
}
