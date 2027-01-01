import {
  computed,
  effect,
  inject,
  Injectable,
  linkedSignal,
  Signal,
  signal,
  WritableSignal,
} from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { PageEvent } from '@angular/material/paginator';
import { FileDownloadService, TOption, TTableSortState } from 'hmdm-ui-kit';
import { filter, finalize, of, Subject, Subscription, switchMap, take, tap } from 'rxjs';
import { DevicesService } from '../../entity/device/services/devices.service';
import { TSearchDevicesRequest } from '../../entity/device/types/search-devices-request.type';
import { TDevicesSettingsDTO } from '../../entity/settings/types/devices-settings-dto.type';
import { DevicesSettingsFacadeService } from '../../settings/services/devices-settings-facade.service';
import { ConfigurationService } from '../../shared/services/configuration.service';
import { GroupService } from '../../shared/services/group.service';
import { SettingsFacadeService } from '../../shared/services/settings-facade.service';
import { UserStateService } from '../../shared/services/user-state.service';
import { TGroup } from '../../shared/types/group.type';
import { TOptional } from '../../shared/types/optional.type';
import { ConfigurationBulkDialog } from '../components/configuration-bulk-dialog/configuration-bulk-dialog';
import { GroupBulkDialog } from '../components/group-bulk-dialog/group-bulk-dialog';
import { DEVICE_ONLINE_STATUS } from '../const/device-online-status-options.const';
import { CUSTOM_TIME_VALUE } from '../const/device-time-options.const';
import { DEVICES_SORT_MAPPER } from '../const/devices-sort-mapper.const';
import { TConfiguration } from '../../entity/configuration/types/configuration.type';
import { TSearchDevicesFormValue } from '../types/search-devices-form-value.type';
import { LicenseService } from '../../auth/services/license.service';

const DEFAULT_PAGE: PageEvent = { pageIndex: 0, pageSize: 50, length: 0 };

@Injectable({ providedIn: 'root' })
export class DevicesFacadeService {
  private readonly devicesService: DevicesService = inject(DevicesService);
  private readonly groupService: GroupService = inject(GroupService);
  private readonly configurationsService: ConfigurationService = inject(ConfigurationService);
  private readonly dialog = inject(MatDialog);
  private readonly userService = inject(UserStateService);
  private readonly settingsService = inject(DevicesSettingsFacadeService);
  private readonly settingsFacadeService = inject(SettingsFacadeService);
  private readonly licenseService = inject(LicenseService);
  private readonly fileDownloadService = inject(FileDownloadService);

  private readonly SORT_MAPPER: Record<string, string> = DEVICES_SORT_MAPPER;
  private readonly session = this.userService.session;
  readonly filterScope = computed(() => {
    const user = this.userService.currentUser();
    return user ? `${user.customerId}:${user.id}` : null;
  });
  private readonly _data = linkedSignal({ source: this.session, computation: (): any[] => [] });
  private readonly _totalItems = linkedSignal({ source: this.session, computation: () => 0 });
  private readonly _deviceSettings = linkedSignal({ source: this.session, computation: (): TDevicesSettingsDTO | null => null });

  private pageData: PageEvent = { ...DEFAULT_PAGE };
  private readonly sortData = linkedSignal({ source: this.session, computation: (): TTableSortState | null => null });
  readonly activeSort = this.sortData.asReadonly();
  private readonly formData = linkedSignal({
    source: this.session, computation: (): TOptional<TSearchDevicesFormValue> | null => null,
  });
  private readonly _searchTerm = linkedSignal({ source: this.session, computation: () => '' });
  readonly searchTerm = this._searchTerm.asReadonly();
  private readonly lastRequestBody = linkedSignal({
    source: this.session, computation: (): TSearchDevicesRequest | null => null,
  });
  private request?: Subscription;
  private readonly loadFinished = new Subject<number>();
  readonly loadFinished$ = this.loadFinished.asObservable();
  private readonly lastSuccess = linkedSignal({ source: this.session, computation: (): number | null => null });
  readonly lastSuccessfulLoad = this.lastSuccess.asReadonly();

  deviceSettings: Signal<TDevicesSettingsDTO | null> = this._deviceSettings.asReadonly();
  isLoadingDevices: WritableSignal<boolean> = signal(true);
  isLoadingSettings: WritableSignal<boolean> = signal(false);
  isUpdatingSilently: WritableSignal<boolean> = signal(false);
  isExporting: WritableSignal<boolean> = signal(false);
  data: Signal<any[]> = this._data.asReadonly();
  totalItems: Signal<number> = this._totalItems.asReadonly();
  groups: Signal<TOption<number>[]> = computed(() =>
    this.groupsToOption(this.groupService.allGroups()),
  );
  configurations: Signal<TOption<number>[]> = computed(() =>
    this.configurationsToOption(this.configurationsService.allConfigurations()),
  );

  constructor() {
    this.isLoadingSettings.set(true);
    let previous = this.session();

    effect(() => {
      const currentUser = this.userService.currentUser();

      const session = this.session();
      if (previous && previous !== session) {
        this.request?.unsubscribe();
        this.resetPagination();
      }
      previous = session;
      if (currentUser) {
        this.fetchDeviceSettings();
      } else {
        this.isLoadingSettings.set(false);
      }
    });
  }

  fetchDeviceSettings() {
    const session = this.session();
    const currentUser = this.userService.currentUser();
    const roleId = currentUser?.userRole.id;

    if (!roleId) {
      this.isLoadingSettings.set(false);
      return;
    }

    this.settingsService
      .getDevicesSettingsByRole(roleId)
      .pipe(
        take(1),
        tap((settings) => {
          if (session === this.session()) this._deviceSettings.set(settings);
        }),
        finalize(() => this.isLoadingSettings.set(false)),
      )
      .subscribe();
  }

  searchDevices(opts?: { force: boolean }): void {
    const body = this.getRequestBody();
    const previous = this.lastRequestBody();

    const isSameRequest =
      previous !== null && JSON.stringify(previous) === JSON.stringify(body);

    if (isSameRequest && !opts?.force) {
      return;
    }

    this.lastRequestBody.set(body);
    this.loadDevices(body);
  }

  private loadDevices(body: TSearchDevicesRequest, silent = false): Subscription | undefined {
    const session = this.session();
    if (!session) return;
    this.request?.unsubscribe();
    const loading = silent ? this.isUpdatingSilently : this.isLoadingDevices;
    loading.set(true);
    this.request = this.devicesService
      .getAllDevices(body)
      .pipe(
        take(1),
        switchMap(response => {
          const { items, totalItemsCount } = response.data;
          const lastPage = Math.max(1, Math.ceil(totalItemsCount / body.pageSize));
          if (session !== this.session() || items.length || body.pageNum <= lastPage) {
            return of(response);
          }
          // A deletion or reassignment can remove the entire page. Retry at most once.
          const corrected = { ...body, pageNum: lastPage };
          const page = totalItemsCount ? this.devicesService.getAllDevices(corrected) : of(response);
          return page.pipe(tap(() => {
            if (session === this.session()) {
              this.pageData.pageIndex = lastPage - 1;
              this.lastRequestBody.set(corrected);
            }
          }));
        }),
        finalize(() => {
          loading.set(false);
          if (session === this.session()) this.loadFinished.next(this.pageData.pageIndex);
        }),
      )
      .subscribe({
        next: (response) => {
          if (session !== this.session()) return;
          this._data.set(response.data.items || []);
          this._totalItems.set(response.data.totalItemsCount || 0);
          this.lastSuccess.set(Date.now());
        },
        error: (error) => {
          if (session !== this.session() || silent) return;
          this.lastRequestBody.set(null);
          console.error('Error fetching devices:', error);
          this._data.set([]);
          this._totalItems.set(0);
        },
      });
    return this.request;
  }

  refreshDeviceCount(): void {
    this.forceSearchDevices();
    this.settingsFacadeService.fetchSettings().subscribe();
    this.licenseService.refreshLicenses();
  }

  updateSearchData(term: string): void {
    this._searchTerm.set(term);
  }

  resetTable(): void {
    this.pageData = { ...DEFAULT_PAGE };
    this.sortData.set(null);
    this.formData.set(null);
  }

  updateFormData(data: TOptional<TSearchDevicesFormValue>): void {
    this.formData.set(data);
  }

  updatePage($event: PageEvent): void {
    this.pageData = $event;
    this.searchDevices();
  }

  updateSort($event: TTableSortState | null): void {
    if (this.sortData() === $event) {
      return;
    }

    this.sortData.set($event);
    this.resetPagination();
    this.searchDevices();
  }

  deleteSelectedDevices(ids: number[], onDeleted?: () => void): void {
    this.devicesService
      .deleteBulk(ids)
      .pipe(take(1), filter(response => response.status === 'OK'))
      .subscribe(() => {
        onDeleted?.();
        this.refreshDeviceCount();
      });
  }

  openSetGroupDialog(ids: number[]): void {
    this.dialog
      .open(GroupBulkDialog, { data: ids })
      .afterClosed()
      .pipe(take(1), filter(Boolean))
      .subscribe(() => this.forceSearchDevices());
  }

  openSetConfigurationDialog(ids: number[]): void {
    this.dialog
      .open(ConfigurationBulkDialog, { data: ids })
      .afterClosed()
      .pipe(take(1), filter(Boolean))
      .subscribe(() => this.forceSearchDevices());
  }

  resetPagination(): void {
    this.pageData.pageIndex = 0;
  }

  silentUpdateDevices(): Subscription | undefined {
    if (this.request && !this.request.closed) return;
    return this.loadDevices(this.lastRequestBody() ?? this.getRequestBody(), true);
  }

  exportDevices(): void {
    if (this.isExporting()) return;
    const session = this.session();
    if (!session) return;
    this.isExporting.set(true);
    const body = this.lastRequestBody() ?? this.getRequestBody();
    this.devicesService
      .exportDevices(body)
      .pipe(
        take(1),
        finalize(() => this.isExporting.set(false)),
      )
      .subscribe({
        next: (content) => {
          if (session === this.session()) {
            this.fileDownloadService.downloadArrayBuffer('devices.csv', content, 'text/csv;charset=utf-8');
          }
        },
        error: () => {},
      });
  }

  private forceSearchDevices(): void {
    this.searchDevices({ force: true });
  }

  private getRequestBody(): TSearchDevicesRequest {
    const sort = this.sortData();
    const sortBy = this.SORT_MAPPER[sort?.sortBy || ''] ?? null;
    const formData: TOptional<TSearchDevicesFormValue> = this.formData() ?? {};
    const { status, time, customTime, enrollmentDate, ...searchFields } = formData;

    const requestBody: TSearchDevicesRequest = {
      ...searchFields,
      value: this.searchTerm(),
      pageNum: this.pageData.pageIndex + 1,
      pageSize: this.pageData.pageSize,
      sortBy,
      sortDir: sort?.sortDir || 'asc',
      enrollmentDateFrom: enrollmentDate?.start
        ? new Date(enrollmentDate.start).toISOString()
        : null,
      enrollmentDateTo: enrollmentDate?.end ? new Date(enrollmentDate.end).toISOString() : null,
      androidVersion: formData.androidVersion || null,
      launcherVersion: formData.launcherVersion || null,
      ...this.getOnlineStatusParams(status, time, customTime),
    };

    return requestBody;
  }

  private getOnlineStatusParams(
    status: string | null | undefined,
    time: string | null | undefined,
    customTime: string | null | undefined,
  ): Pick<TSearchDevicesRequest, 'onlineLaterMillis' | 'onlineEarlierMillis'> {
    const minutes = time === CUSTOM_TIME_VALUE ? Number(customTime) : Number(time);

    if (!status || !time || !minutes || minutes <= 0) {
      return { onlineLaterMillis: null, onlineEarlierMillis: null };
    }

    const millis = minutes * 60_000;

    return status === DEVICE_ONLINE_STATUS.ONLINE
      ? { onlineLaterMillis: millis, onlineEarlierMillis: null }
      : { onlineLaterMillis: null, onlineEarlierMillis: millis };
  }

  private groupsToOption(response: TGroup[]): TOption<number>[] {
    return response.map((group) => ({ value: group.id, viewValue: group.name }));
  }

  private configurationsToOption(response: TConfiguration[]): TOption<number>[] {
    return response.map((config) => ({ value: config.id, viewValue: config.name }));
  }
}
