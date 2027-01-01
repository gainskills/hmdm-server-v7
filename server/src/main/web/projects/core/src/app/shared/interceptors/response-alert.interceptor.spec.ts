import { HttpClient, HttpContext, HttpErrorResponse, HttpRequest, HttpResponse, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { SKIP_ALERT } from 'hmdm-ui-kit';
import { of } from 'rxjs';
import { SnackBarService } from '../services/snack-bar.service';
import { responseAlertInterceptor } from './response-alert.interceptor';

describe('responseAlertInterceptor', () => {
  let http: HttpClient;
  let requests: HttpTestingController;
  let messages: string[];

  beforeEach(() => {
    messages = [];
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([responseAlertInterceptor])),
        provideHttpClientTesting(),
        { provide: SnackBarService, useValue: { error: (message: string) => messages.push(message) } },
      ],
    });
    http = TestBed.inject(HttpClient);
    requests = TestBed.inject(HttpTestingController);
  });
  afterEach(() => requests.verify());

  it('accepts HTTP/2 success without a reason phrase', () => {
    const response = new HttpResponse({ body: { status: 'OK', data: 1 }, status: 200 });
    // HttpTestingController.flush replaces an empty reason phrase with "OK".
    Object.defineProperty(response, 'statusText', { value: '' });
    let result: unknown;
    TestBed.runInInjectionContext(() => responseAlertInterceptor(
      new HttpRequest('GET', 'success'), () => of(response),
    )).subscribe(value => result = value);
    expect(result).toBe(response);
    expect(messages).toEqual([]);
  });

  it('accepts an empty 204 response without an alert or stream error', () => {
    const response = new HttpResponse({ body: null, status: 204 });
    Object.defineProperty(response, 'statusText', { value: '' });
    let result: unknown = 'unset';
    let failure: unknown;
    TestBed.runInInjectionContext(() => responseAlertInterceptor(
      new HttpRequest('DELETE', 'empty'), () => of(response),
    )).subscribe({ next: value => result = value, error: error => failure = error });
    expect(result).toBe(response);
    expect(failure).toBeUndefined();
    expect(messages).toEqual([]);
  });

  it('retains application error messages and their fallback', () => {
    for (const body of [{ status: 'ERROR', message: 'error.bad' }, { status: 'ERROR' }]) {
      http.get('application').subscribe();
      requests.expectOne('application').flush(body);
    }
    expect(messages).toEqual(['error.bad', 'alerts.unknown.error']);
  });

  it('suppresses alerts when requested without swallowing transport failures', () => {
    const context = new HttpContext().set(SKIP_ALERT, true);
    http.get('handled', { context }).subscribe();
    requests.expectOne('handled').flush({ status: 'ERROR', message: 'handled' });
    let failure: HttpErrorResponse | undefined;
    http.get('failed', { context }).subscribe({ error: error => failure = error });
    requests.expectOne('failed').flush(null, { status: 500, statusText: 'Server Error' });
    expect(failure?.status).toBe(500);
    expect(messages).toEqual([]);
  });

  it('preserves session-expiry suppression and other transport feedback', () => {
    for (const status of [403, 500]) {
      let failure: HttpErrorResponse | undefined;
      http.get('transport').subscribe({ error: error => failure = error });
      requests.expectOne('transport').flush(null, { status, statusText: 'Error' });
      expect(failure?.status).toBe(status);
    }
    expect(messages).toEqual(['alerts.internal.server.error']);
  });
});
