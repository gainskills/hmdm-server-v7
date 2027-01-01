import { Component, inject, OnInit, ViewChild, ChangeDetectionStrategy } from '@angular/core';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import {
  BaseComponent,
  LoaderDirective,
  MatButtonModule,
  MatCardModule,
  MatDividerModule,
  MatIconModule,
  MatTabsModule,
  SearchContainer,
  TranslatePipe,
} from 'hmdm-ui-kit';
import { debounce, distinctUntilChanged, merge, of, startWith, Subject, timer } from 'rxjs';
import { TasksDialogService } from '../../services/tasks-dialog.service';
import { TasksFacadeService } from '../../services/tasks-facade.service';
import { TasksTable } from '../tasks-table/tasks-table';

@Component({
  selector: 'push-tasks',
  templateUrl: './tasks.html',
  styleUrl: './tasks.scss',
  changeDetection: ChangeDetectionStrategy.Eager,
  providers: [TasksFacadeService, TasksDialogService],
  imports: [
    LoaderDirective,
    MatCardModule,
    SearchContainer,
    TasksTable,
    ReactiveFormsModule,
    TranslatePipe,
    MatDividerModule,
    MatIconModule,
    MatTabsModule,
    MatButtonModule,
  ],
})
export class Tasks extends BaseComponent implements OnInit {
  @ViewChild('table') table!: TasksTable;

  private readonly tasksFacadeService = inject(TasksFacadeService);
  private readonly tasksDialogService = inject(TasksDialogService);

  tableSearchControl: FormControl<string> = new FormControl('', { nonNullable: true });
  isLoadingTasks = this.tasksFacadeService.isLoadingTasks;

  readonly searchNow = new Subject<void>();

  ngOnInit(): void {
    merge(this.tableSearchControl.valueChanges.pipe(distinctUntilChanged()), this.searchNow)
      .pipe(
        startWith(null),
        debounce(change => change === undefined ? of(0) : timer(300)),
        this.untilDestroyed(),
      )
      .subscribe(() => {
        this.table?.resetPagination();
        this.tasksFacadeService.setSearchTerm(this.tableSearchControl.value);
      });
  }

  onNewTaskClick(): void {
    this.tasksDialogService.openTaskDialog();
  }
}
