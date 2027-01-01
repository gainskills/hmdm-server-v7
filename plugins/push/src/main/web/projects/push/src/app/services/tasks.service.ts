import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { THttpPageableResponse, THttpResponse } from 'hmdm-ui-kit';
import { filter, map, Observable } from 'rxjs';
import { TSearchTasksRequest } from '../types/search-tasks-request.type';
import { TTaskDTO } from '../types/task-dto.type';
import { TTaskFormValue } from '../types/task-form.type';

@Injectable({
  providedIn: 'root',
})
export class TasksService {
  private readonly http: HttpClient = inject(HttpClient);

  search(body: TSearchTasksRequest): Observable<{ items: TTaskDTO[]; totalItemsCount: number }> {
    return this.http
      .post<THttpPageableResponse<TTaskDTO>>('rest/private/plugin-push/searchTasks', body)
      .pipe(
        filter(response => response?.status === 'OK'),
        map(response => response.data),
      );
  }

  save(
    task: Omit<TTaskFormValue, 'customMessageType'> & { id?: number },
  ): Observable<THttpResponse<void>> {
    return this.http.put<THttpResponse<void>>('rest/private/plugin-push/task', task);
  }

  delete(taskId: number): Observable<void> {
    return this.http
      .delete<THttpResponse<void>>(`rest/private/plugin-push/task/${taskId}`)
      .pipe(filter(response => response?.status === 'OK'), map(response => response.data));
  }
}
