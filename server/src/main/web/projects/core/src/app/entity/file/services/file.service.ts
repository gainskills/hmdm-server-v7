import { HttpClient, HttpEvent, HttpEventType, HttpResponse, HttpUploadProgressEvent } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { THttpResponse } from 'hmdm-ui-kit';
import { filter, map, Observable, switchMap } from 'rxjs';
import { TFilesFormValue } from '../../../files/types/files-form.type';
import { TFileUploadResult } from '../../application/types/file-upload-result.type';
import { TCreateFileRequest } from '../types/create-file.request.type';
import { TFileConfigDTO } from '../types/file-config-dto.type';
import { TFileDTO } from '../types/file-dto.type';
import { TLimitResponse } from '../types/limit-response.type';

function requireOk<T>(response: THttpResponse<T>): T {
  if (response?.status !== 'OK') {
    throw new Error(response?.message || 'Request failed');
  }
  return response.data;
}

@Injectable({
  providedIn: 'root',
})
export class FileService {
  private http: HttpClient = inject(HttpClient);

  searchFiles(text?: string): Observable<TFileDTO[]> {
    const url = text
      ? `rest/private/web-ui-files/search/${encodeURIComponent(text)}`
      : 'rest/private/web-ui-files/search';

    return this.http.get<THttpResponse<TFileDTO[]>>(url).pipe(map((response) => response.data));
  }

  createFile(value: TFilesFormValue): Observable<TFileDTO> {
    if (value.file) {
      return this.uploadFile(value.file).pipe(
        switchMap((uploadResult: TFileUploadResult) => {
          const request: TCreateFileRequest = {
            description: value.description,
            devicePath: value.devicePath,
            external: value.external,
            replaceVariables: value.replaceVariables,
            filePath: value.filePath,
            tmpPath: uploadResult.serverPath,
          };

          return this.http
            .post<THttpResponse<TFileDTO>>('rest/private/web-ui-files/update', request)
            .pipe(map(requireOk));
        }),
      );
    } else {
      const request: TCreateFileRequest = {
        description: value.description,
        devicePath: value.devicePath,
        external: value.external,
        replaceVariables: value.replaceVariables,
        externalUrl: value.externalUrl,
      };

      return this.http
        .post<THttpResponse<TFileDTO>>('rest/private/web-ui-files/update', request)
        .pipe(map(requireOk));
    }
  }

  updateFile(file: TFileDTO): Observable<TFileDTO> {
    return this.http
      .post<THttpResponse<TFileDTO>>('rest/private/web-ui-files/update', file)
      .pipe(map(requireOk));
  }

  deleteFile(file: TFileDTO): Observable<void> {
    return this.http
      .post<THttpResponse<void>>(`rest/private/web-ui-files/remove`, file)
      .pipe(map(requireOk));
  }

  getFileConfigurations(fileId: number): Observable<TFileConfigDTO[]> {
    return this.http
      .get<THttpResponse<TFileConfigDTO[]>>(`rest/private/web-ui-files/configurations/${fileId}`)
      .pipe(map((response) => response.data));
  }

  updateFileConfigurations(fileId: number, configurations: TFileConfigDTO[]): Observable<void> {
    return this.http
      .post<THttpResponse<void>>('rest/private/web-ui-files/configurations', {
        configurations,
        fileId,
      })
      .pipe(map(requireOk));
  }

  getStorageLimit(): Observable<TLimitResponse> {
    return this.http
      .get<THttpResponse<TLimitResponse>>('rest/private/web-ui-files/limit')
      .pipe(map((response) => response.data));
  }

  uploadFile(file: File): Observable<TFileUploadResult> {
    const formData = new FormData();
    formData.append('file', file);

    return this.http
      .post<THttpResponse<TFileUploadResult>>('rest/private/web-ui-files/raw', formData)
      .pipe(map(requireOk));
  }

  uploadFileWithProgress(file: File): Observable<number | TFileUploadResult> {
    const formData = new FormData();
    formData.append('file', file);

    return this.http
      .post<THttpResponse<TFileUploadResult>>('rest/private/web-ui-files/raw', formData, {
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
          return requireOk(event.body as THttpResponse<TFileUploadResult>);
        }),
      );
  }

  createFileFromUpload(
    value: TFilesFormValue,
    uploadResult: TFileUploadResult,
  ): Observable<TFileDTO> {
    const request: TCreateFileRequest = {
      description: value.description,
      devicePath: value.devicePath,
      external: value.external,
      replaceVariables: value.replaceVariables,
      filePath: value.filePath,
      tmpPath: uploadResult.serverPath,
    };

    return this.http
      .post<THttpResponse<TFileDTO>>('rest/private/web-ui-files/update', request)
      .pipe(map(requireOk));
  }
}
