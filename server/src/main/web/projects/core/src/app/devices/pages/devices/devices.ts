import {
  afterRenderEffect,
  Component,
  computed,
  effect,
  inject,
  linkedSignal,
  NgZone,
  OnDestroy,
  OnInit,
  signal,
  TemplateRef,
  untracked,
  ViewChild,
  WritableSignal,
  ChangeDetectionStrategy,
} from '@angular/core';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { MatBadgeModule } from '@angular/material/badge';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatDialog } from '@angular/material/dialog';
import { MatDivider } from '@angular/material/divider';
import { MatIconModule } from '@angular/material/icon';
import { MatMenuModule } from '@angular/material/menu';
import { PageEvent } from '@angular/material/paginator';
import { MatProgressSpinner } from '@angular/material/progress-spinner';
import { TranslatePipe } from '@ngx-translate/core';
import {
  BaseComponent,
  ConfirmDialog,
  LoaderDirective,
  SearchContainer,
  Table,
  TTableConfig,
  TTableSortState,
} from 'hmdm-ui-kit';
import { debounceTime, filter, fromEvent, Subscription, take } from 'rxjs';
import { HasPermissionDirective } from '../../../shared/directives/has-permission.directive';
import { SettingsFacadeService } from '../../../shared/services/settings-facade.service';
import { UserStateService } from '../../../shared/services/user-state.service';
import { DevicesFormDialog } from '../../components/devices-form-dialog/devices-form-dialog';
import { DevicesForm } from '../../components/search-devices-form/devices-form';
import { DeviceTableConfig } from '../../configuration/devices-table.config';
import { DevicesFacadeService } from '../../services/devices-facade.service';
import { TDevice } from '../../types/device.type';
import { LicenseService } from '../../../auth/services/license.service';
import { DeviceLicenseAlertDialog } from '../../components/device-license-alert-dialog/device-license-alert-dialog';

const REFRESH_MS = 120_000;

@Component({
  selector: 'core-devices',
  templateUrl: './devices.html',
  styleUrl: './devices.scss',
  changeDetection: ChangeDetectionStrategy.Eager,
  imports: [
    ReactiveFormsModule,
    MatCardModule,
    MatButtonModule,
    MatDivider,
    MatIconModule,
    Table,
    HasPermissionDirective,
    DevicesForm,
    MatMenuModule,
    TranslatePipe,
    MatBadgeModule,
    SearchContainer,
    LoaderDirective,
    MatProgressSpinner,
  ],
})
export class Devices extends BaseComponent implements OnInit, OnDestroy {
  @ViewChild('table') table!: Table<TDevice>;
  @ViewChild('filtersTemplate', { read: TemplateRef }) filtersTemplate!: TemplateRef<any>;

  private readonly devicesFacadeService = inject(DevicesFacadeService);
  private readonly zone = inject(NgZone);
  private readonly session = inject(UserStateService).session;
  private refreshTimer?: number;
  private refreshRequest?: Subscription;
  private readonly deviceTableConfig = inject(DeviceTableConfig);
  private readonly dialog = inject(MatDialog);
  private readonly settingsFacadeService = inject(SettingsFacadeService);
  private readonly licenseService = inject(LicenseService);

  isShowMore: WritableSignal<boolean> = signal<boolean>(false);
  isSearchMenuOpen: WritableSignal<boolean> = signal<boolean>(false);
  tableConfig: TTableConfig = this.deviceTableConfig.getConfig();
  tableData = this.devicesFacadeService.data;
  readonly activeSort = this.devicesFacadeService.activeSort;
  selectedDevices: WritableSignal<TDevice[]> = signal<TDevice[]>([]);
  totalItems = this.devicesFacadeService.totalItems;
  // Persistence directives read storage only on init. Remount both controls per session.
  readonly searchControls = computed(() => {
    const session = this.session();
    const scope = this.devicesFacadeService.filterScope();
    return session && scope ? [{ session, scope, control: new FormControl<string>('') }] : [];
  });
  readonly activeFiltersCnt = linkedSignal({ source: this.session, computation: () => 0 });
  isLoadingDevices = this.devicesFacadeService.isLoadingDevices;
  isLoadingSettings = this.devicesFacadeService.isLoadingSettings;
  isUpdatingSilently = this.devicesFacadeService.isUpdatingSilently;
  isExporting = this.devicesFacadeService.isExporting;

  isDeviceLimitReached = computed(() => {
    const s = this.settingsFacadeService.settings();
    return !!s && s.deviceLimit > 0 && s.deviceCount >= s.deviceLimit;
  });

  isDeviceLimitByLicenseReached = computed(() => {
    const s = this.settingsFacadeService.settings();
    const l = this.licenseService.pluginLicenseKeyData();

    if (!s || !l) return false;

    const deviceCount = s.deviceCount ?? 0;
    const licenseDevices = l.devices ?? 0;

    return licenseDevices > 0 && deviceCount >= licenseDevices;
  });

  constructor() {
    super();

    // Persistence directives restore both controls during rendering, including on customer changes.
    afterRenderEffect((onCleanup) => {
      const current = this.searchControls()[0];
      if (!current) return;
      untracked(() => this.onSearchClick());
      const search = current.control.valueChanges
        .pipe(debounceTime(1000))
        .subscribe(value => {
          if (current.session !== this.session() || (value || '') === this.devicesFacadeService.searchTerm()) return;
          this.onSearchClick();
        });
      const visibility = this.zone.runOutsideAngular(() =>
        fromEvent(document, 'visibilitychange').subscribe(() => {
          const last = this.devicesFacadeService.lastSuccessfulLoad();
          this.scheduleRefresh(last === null ? 0 : last + REFRESH_MS - Date.now());
        }),
      );
      onCleanup(() => {
        search.unsubscribe();
        visibility.unsubscribe();
        clearTimeout(this.refreshTimer);
      });
    });

    effect(() => {
      const rows = this.tableData();
      const selection = this.table?.selection;
      if (!selection?.hasValue()) return;
      const ids = new Set(selection.selected.map((row) => row.id));
      selection.setSelection(...rows.filter((row) => row.id != null && ids.has(row.id)));
    });

    effect(() => {
      // Rebuild on session change even before the new role's column settings arrive.
      if (this.session()) {
        this.tableConfig = this.deviceTableConfig.getConfig();
      }
    });
  }

  ngOnInit(): void {
    if (!this.licenseService.pluginLicenseKeyData()) {
      this.licenseService.getPluginLicenseKey().subscribe({ error: () => {} });
    }

    this.devicesFacadeService.resetTable();

    this.devicesFacadeService.loadFinished$
      .pipe(this.untilDestroyed())
      .subscribe(pageIndex => {
        this.table?.currentPageIndex.set(pageIndex);
        this.scheduleRefresh(REFRESH_MS);
      });
  }

  private scheduleRefresh(delay: number): void {
    clearTimeout(this.refreshTimer);
    const session = this.session();
    if (!session || document.hidden) return;
    this.zone.runOutsideAngular(() => {
      this.refreshTimer = window.setTimeout(() => {
        if (document.hidden || session !== this.session() || this.isUpdatingSilently()) return;
        this.zone.run(() => {
          this.refreshRequest = this.devicesFacadeService.silentUpdateDevices();
        });
      }, Math.max(0, delay));
    });
  }

  onTableSortChange($event: TTableSortState | null): void {
    this.devicesFacadeService.updateSort($event);
  }

  onTablePageChange($event: PageEvent): void {
    this.devicesFacadeService.updatePage($event);
  }

  onTableSelectionChange($event: TDevice[]): void {
    this.selectedDevices.set($event);
  }

  onShowMoreClick(): void {
    this.isShowMore.set(!this.isShowMore());
  }

  toggleSearchMenu(): void {
    this.isSearchMenuOpen.set(!this.isSearchMenuOpen());
  }

  onSearchClick(): void {
    this.table?.selection.clear();
    this.table?.resetPagination();
    this.devicesFacadeService.resetPagination();
    this.devicesFacadeService.updateSearchData(this.searchControls()[0]?.control.value || '');
    this.devicesFacadeService.searchDevices({ force: true });
  }

  onExportClick(): void {
    this.devicesFacadeService.exportDevices();
  }

  onAddClick(): void {
    if (this.isDeviceLimitByLicenseReached()) {
      this.dialog
        .open(DeviceLicenseAlertDialog, {
          minWidth: '400px',
        })
        .afterClosed()
        .pipe(take(1), filter(Boolean))
        .subscribe(() => {
          this.openDeviceFormDialog();
        });
    } else {
      this.openDeviceFormDialog();
    }
  }

  private openDeviceFormDialog(): void {
    this.dialog
      .open(DevicesFormDialog, {
        minWidth: '400px',
      })
      .afterClosed()
      .pipe(take(1), filter(Boolean))
      .subscribe(() => this.devicesFacadeService.refreshDeviceCount());
  }

  onSetConfigurationClick(): void {
    this.devicesFacadeService.openSetConfigurationDialog(this.getSelectedDeviceIds());
  }

  onSetGroupClick(): void {
    this.devicesFacadeService.openSetGroupDialog(this.getSelectedDeviceIds());
  }

  onDeleteClick(): void {
    this.dialog
      .open(ConfirmDialog, {
        data: {
          title: '',
          message: 'question.delete.device.bulk',
          confirmButtonText: 'button.delete',
          cancelButtonText: 'button.cancel',
        },
      })
      .afterClosed()
      .pipe(take(1), filter(Boolean))
      .subscribe(() => {
        this.devicesFacadeService.deleteSelectedDevices(this.getSelectedDeviceIds(), () => {
          this.table.selection.clear();
        });
      });
  }

  onFormValueChange($event: any): void {
    this.devicesFacadeService.updateFormData($event);

    this.activeFiltersCnt.set(
      Object.values($event).reduce((acc: number, value) => {
        if (!value) return acc;

        if (typeof value === 'object' && !Array.isArray(value)) {
          return Object.values(value).some((innerValue) => innerValue) ? acc + 1 : acc;
        }

        return acc + 1;
      }, 0),
    );
  }

  override ngOnDestroy(): void {
    super.ngOnDestroy();
    this.refreshRequest?.unsubscribe();
  }

  private getSelectedDeviceIds(): number[] {
    return this.selectedDevices()
      .map((device) => device.id)
      .filter((id): id is number => id !== undefined);
  }
}
