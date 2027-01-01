import { HttpClient, HttpContext } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { THttpPageableResponse } from 'hmdm-ui-kit';
import { map, Observable } from 'rxjs';
import { TDeviceInfo } from '../../../devices/types/device-info.type';
import { THttpResponse } from 'hmdm-ui-kit';
import { TAppSettingsDTO } from '../../configuration/types/app-settings-dto.type';
import { TConfigurationBulkRequest } from '../types/configuration-bulk-request.type';
import { TDeviceDTO } from '../types/device-dto.type';
import { TGroupBulkRequest } from '../types/group-bulk-request.type';
import { TSearchDevicesRequest } from '../types/search-devices-request.type';

@Injectable({ providedIn: 'root' })
export class DevicesService {
  private readonly httpClient: HttpClient = inject(HttpClient);

  getAllDevices(
    body: TSearchDevicesRequest,
    context?: HttpContext,
  ): Observable<THttpPageableResponse<any>> {
    return this.httpClient.post(`rest/private/devices/search`, body, { context }).pipe(
      map((response: any) => {
        if (response.status !== 'OK') throw new Error(response.message || 'Device search failed');
        return {
          data: {
            items: response.data.devices.items.map((device: any) => ({
              ...device,
              requiredLauncherVersion: device.launcherVersion,
              launcherVersion: device.launcherPkg
                ? (device.info as TDeviceInfo | undefined)?.applications?.find(
                    (app) => app?.pkg === device.launcherPkg,
                  )?.version
                : undefined,
              configuration: response.data.configurations[device.configurationId],
            })),
            totalItemsCount: response.data.devices.totalItemsCount,
          },
          message: response.message,
          status: response.status,
        };
      }),
    );
  }

  getDeviceByNumber(
    number: string,
    context?: HttpContext,
  ): Observable<THttpResponse<{ oldNumber?: string | null; lastUpdate?: number | null }>> {
    return this.httpClient.get<
      THttpResponse<{ oldNumber?: string | null; lastUpdate?: number | null }>
    >(`rest/private/devices/number/${encodeURIComponent(number)}`, { context });
  }

  // Number for a new device, not used by any device
  getFreeDeviceNumber(): Observable<THttpResponse<string>> {
    return this.httpClient.get<THttpResponse<string>>(`rest/private/devices/freeNumber`);
  }

  createDevice(body: TDeviceDTO): Observable<THttpResponse<null>> {
    return this.httpClient.put<THttpResponse<null>>(`rest/private/devices`, body);
  }

  updateDevice(body: TDeviceDTO): Observable<THttpResponse<null>> {
    return this.httpClient.put<THttpResponse<null>>(`rest/private/devices`, body);
  }

  delete(id: number): Observable<THttpResponse<null>> {
    return this.httpClient.delete<THttpResponse<null>>(`rest/private/devices/${id}`);
  }

  deleteBulk(ids: number[]): Observable<THttpResponse<null>> {
    return this.httpClient.post<THttpResponse<null>>(`rest/private/devices/deleteBulk`, { ids });
  }

  groupBulk(body: TGroupBulkRequest): Observable<THttpResponse<null>> {
    return this.httpClient.post<THttpResponse<null>>(`rest/private/devices/groupBulk`, body);
  }

  configurationBulk(body: TConfigurationBulkRequest, onlyUnreported = false): Observable<THttpResponse<number | null>> {
    const params = onlyUnreported ? { onlyUnreported } : undefined;
    return this.httpClient.put<THttpResponse<number | null>>('rest/private/devices', body, { params });
  }

  getApplicationSettings(id: number): Observable<THttpResponse<TAppSettingsDTO[]>> {
    return this.httpClient.get<THttpResponse<TAppSettingsDTO[]>>(
      `rest/private/devices/${id}/applicationSettings`,
    );
  }

  saveApplicationSettings(id: number, settings: TAppSettingsDTO[]): Observable<THttpResponse<null>> {
    return this.httpClient.post<THttpResponse<null>>(
      `rest/private/devices/${id}/applicationSettings`,
      settings,
    );
  }

  exportDevices(body: TSearchDevicesRequest): Observable<ArrayBuffer> {
    return this.httpClient.post('rest/private/devices/export', body, {
      responseType: 'arraybuffer',
    });
  }
}
