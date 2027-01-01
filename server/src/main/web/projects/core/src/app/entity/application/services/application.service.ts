import { HttpClient, HttpEvent, HttpEventType, HttpResponse, HttpUploadProgressEvent } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { THttpResponse } from 'hmdm-ui-kit';
import { filter, map, Observable } from 'rxjs';
import { TApplicationCategory } from '../types/application-category.type';
import { TApplicationDTO } from '../types/application-dto.type';
import { TCreateApplicationRequest } from '../types/create-application-request.type';
import { TVersionDTO } from '../types/version-dto.type';
import { TCreateVersionRequest } from '../types/create-version-request.type';
import { EApplicationType } from '../enum/application-type.enum';
import { TFileUploadResult } from '../types/file-upload-result.type';
import { TUpdateVersionRequest } from '../types/update-version-request.type';
import { TValidatePkgRequest } from '../types/validate-pkg-request.type';
import { EApplicationArchitecture } from '../enum/application-architecture.enum';

@Injectable({
  providedIn: 'root',
})
export class ApplicationService {
  private http: HttpClient = inject(HttpClient);

  private readonly APPLICATION_TYPE_URL_MAP: Record<EApplicationType, string> = {
    [EApplicationType.APP]: 'android',
    [EApplicationType.WEB]: 'web',
    [EApplicationType.INTENT]: 'web',
  };

  search(name: string | null): Observable<TApplicationDTO[]> {
    const url = name
      ? `rest/private/applications/search/${encodeURIComponent(name)}`
      : `rest/private/applications/search`;
    return this.http.get<THttpResponse<TApplicationDTO[]>>(url).pipe(
      map((response) => {
        return response.data;
      }),
    );
  }

  getApplication(id: number): Observable<TApplicationDTO | null> {
    return this.http.get<THttpResponse<TApplicationDTO>>(`rest/private/applications/${id}`).pipe(
      map((response) => {
        return response.data;
      }),
    );
  }

  getCategories(): Observable<TApplicationCategory[]> {
    return this.http
      .get<THttpResponse<TApplicationCategory[]>>('rest/private/applications/categories')
      .pipe(map((response) => response.data));
  }

  getVersionsByApplicationId(applicationId: number): Observable<TVersionDTO[]> {
    return this.http
      .get<THttpResponse<TVersionDTO[]>>(`rest/private/applications/${applicationId}/versions`)
      .pipe(
        map((response) => {
          return response.data;
        }),
      );
  }

  createApplication(body: TCreateApplicationRequest): Observable<TApplicationDTO> {
    const typeUrl = this.APPLICATION_TYPE_URL_MAP[body.type];

    let requestBody = { ...body };
    if (requestBody.type === EApplicationType.APP) {
      requestBody = {
        ...requestBody,
        arch: requestBody.arch === EApplicationArchitecture.NONE ? null : requestBody.arch,
      };
    }

    return this.http
      .put<THttpResponse<TApplicationDTO>>(`rest/private/applications/${typeUrl}`, requestBody)
      .pipe(
        map((response) => {
          if (response?.status !== 'OK') {
            throw new Error(response?.message || 'Request failed');
          }
          return response.data;
        }),
      );
  }

  createApplicationVersion(body: TCreateVersionRequest): Observable<TVersionDTO> {
    let requestBody = { ...body };
    if (requestBody.type === EApplicationType.APP) {
      requestBody = {
        ...requestBody,
        arch: requestBody.arch === EApplicationArchitecture.NONE ? null : requestBody.arch,
      };
    }

    return this.http
      .put<THttpResponse<TVersionDTO>>('rest/private/applications/versions', requestBody)
      .pipe(
        map((response) => {
          if (response?.status !== 'OK') {
            throw new Error(response?.message || 'Request failed');
          }
          return response.data;
        }),
      );
  }

  updateApplicationVersion(body: TUpdateVersionRequest): Observable<TVersionDTO> {
    return this.http
      .put<THttpResponse<TVersionDTO>>('rest/private/applications/versions', body)
      .pipe(
        map((response) => {
          if (response?.status !== 'OK') {
            throw new Error(response?.message || 'Request failed');
          }
          return response.data;
        }),
      );
  }

  deleteApplicationVersion(versionId: number): Observable<void> {
    return this.http
      .delete<THttpResponse<void>>(`rest/private/applications/versions/${versionId}`)
      .pipe(
        map((response) => {
          if (response?.status !== 'OK') {
            throw new Error(response?.message || 'Request failed');
          }
        }),
      );
  }

  deleteApplication(applicationId: number): Observable<null> {
    return this.http
      .delete<THttpResponse<void>>(`rest/private/applications/${applicationId}`)
      .pipe(
        map((response) => {
          if (response?.status !== 'OK') {
            throw new Error(response?.message || 'Request failed');
          }
          return null;
        }),
      );
  }

  validatePkg(body: TValidatePkgRequest): Observable<TApplicationDTO[]> {
    return this.http
      .put<THttpResponse<TApplicationDTO[]>>('rest/private/applications/validatePkg', body)
      .pipe(map((response) => response.data));
  }

  checkNameExists(name: string): Observable<boolean> {
    return this.search(name).pipe(
      map((apps) => apps.some((app) => app.name.toLowerCase() === name.toLowerCase())),
    );
  }

  uploadFile(file: File): Observable<TFileUploadResult> {
    const formData = new FormData();
    formData.append('file', file);

    return this.http
      .post<THttpResponse<TFileUploadResult>>('rest/private/web-ui-files', formData)
      .pipe(
        map((response) => {
          return response.data;
        }),
      );
  }

  uploadFileWithProgress(file: File): Observable<number | TFileUploadResult> {
    const formData = new FormData();
    formData.append('file', file);

    return this.http
      .post<THttpResponse<TFileUploadResult>>('rest/private/web-ui-files', formData, {
        reportProgress: true,
        observe: 'events',
      })
      .pipe(
        filter(
          (
            event: HttpEvent<THttpResponse<TFileUploadResult>>,
          ): event is HttpUploadProgressEvent | HttpResponse<THttpResponse<TFileUploadResult>> =>
            (event.type === HttpEventType.UploadProgress && !!event.total) ||
            event.type === HttpEventType.Response,
        ),
        map((event) => {
          if (event.type === HttpEventType.UploadProgress) {
            return Math.round((event.loaded / (event.total || 1)) * 100);
          }
          const response = event.body as THttpResponse<TFileUploadResult>;
          if (response?.status !== 'OK') {
            throw new Error(response?.message || 'Upload failed');
          }
          return response.data;
        }),
      );
  }

  getAdminApplications(value?: string): Observable<TApplicationDTO[]> {
    const url = value
      ? `rest/private/applications/admin/search/${encodeURIComponent(value)}`
      : 'rest/private/applications/admin/search';
    return this.http
      .get<THttpResponse<TApplicationDTO[]>>(url)
      .pipe(map((response) => response.data));
  }

  turnIntoCommonApplication(id: number): Observable<void> {
    return this.http
      .get<THttpResponse<void>>(`rest/private/applications/admin/common/${id}`)
      .pipe(map(() => void 0));
  }
}
