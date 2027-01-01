import { HttpContextToken, HttpErrorResponse, HttpEvent, HttpInterceptorFn, HttpResponse } from '@angular/common/http';
import { inject } from '@angular/core';
import { throwError } from 'rxjs';
import { catchError, tap } from 'rxjs/operators';
import { ALERT_STATUS_MESSAGE_MAPPER } from '../const/alert-status-mapper.const';
import { SnackBarService } from 'hmdm-ui-kit';
import { SKIP_ALERT } from 'hmdm-ui-kit';

const UNKNOWN_ERROR_MESSAGE = 'alerts.unknown.error';

// These callers own application feedback, but still need automatic transport feedback.
export const AUTH_HANDLES_APPLICATION_ERROR = new HttpContextToken<boolean>(() => false);

export const responseAlertInterceptor: HttpInterceptorFn = (req, next) => {
  const snackBarService = inject(SnackBarService);
  const skipAlert = req.context.get(SKIP_ALERT);

  return next(req).pipe(
    tap((event: HttpEvent<any>) => {
      if (skipAlert || req.context.get(AUTH_HANDLES_APPLICATION_ERROR)) return;

      if (
        event instanceof HttpResponse &&
        (event.status < 200 || event.status >= 300 || event.body?.status === 'ERROR')
      ) {
        const message = event.body?.message || UNKNOWN_ERROR_MESSAGE;
        snackBarService.error(message);
      }
    }),

    catchError((error: HttpErrorResponse) => {
      const isSessionExpired403 =
        error.status === 403 && !error.headers.has('X-HMDM-Permission-Denied');
      if (!skipAlert && !isSessionExpired403) {
        snackBarService.error(getMessage(error));
      }
      return throwError(() => error);
    }),
  );
};

const getMessage = (request: HttpErrorResponse): string =>
  ALERT_STATUS_MESSAGE_MAPPER[request.status] || UNKNOWN_ERROR_MESSAGE;
