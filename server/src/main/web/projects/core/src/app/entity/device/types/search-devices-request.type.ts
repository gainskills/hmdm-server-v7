import { THttpPageableRequest } from 'hmdm-ui-kit';
import { THttpSortableRequest } from 'hmdm-ui-kit';

export type TSearchDevicesRequest = THttpPageableRequest &
  THttpSortableRequest & {
    androidVersion?: string | null;
    configurationId?: number | null;
    dateFrom?: string | null;
    enrollmentDateFrom?: string | null;
    enrollmentDateTo?: string | null;
    fastSearch?: boolean | null;
    groupId?: number | null;
    imeiChanged?: boolean | null;
    kioskMode?: boolean | null;
    launcherVersion?: string | null;
    mdmMode?: boolean | null;
    onlineLaterMillis?: number | null;
    onlineEarlierMillis?: number | null;
    value?: string | null;
  };
