import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { MatDialog, PLUGIN_IDENTITY, SnackBarService, TranslateModule } from 'hmdm-ui-kit';
import { of, Subject } from 'rxjs';
import { Settings } from './settings';

describe('Push retention settings', () => {
  const url = 'rest/private/plugin-push/settings';
  function setup(withBridge = true, unrestricted = true, withTemplate = false) {
    const session = signal<symbol | null>(Symbol());
    const current = signal<{ userId: number; customerId: number; unrestrictedDevices: boolean } | null>(
      { userId: 42, customerId: 10, unrestrictedDevices: unrestricted });
    let generation = 0;
    const snack = jasmine.createSpyObj('snack', ['success', 'error', 'warning']);
    TestBed.configureTestingModule({ imports: [Settings, TranslateModule.forRoot()], providers: [
      provideHttpClient(), provideHttpClientTesting(),
      { provide: SnackBarService, useValue: snack },
      { provide: MatDialog, useValue: { open: () => ({ afterClosed: () => of(true) }) } },
      ...(withBridge ? [{ provide: PLUGIN_IDENTITY, useValue: { session, current,
        hasPermission: () => true, captureIdentity: () => {
          const g = generation; const s = session(); return () => g === generation && s === session() && s !== null;
        } } }] : []),
    ] });
    if (!withTemplate) TestBed.overrideComponent(Settings, { set: { template: '' } });
    const fixture = TestBed.createComponent(Settings);
    fixture.detectChanges();
    TestBed.tick();
    return { fixture, page: fixture.componentInstance, http: TestBed.inject(HttpTestingController),
      snack, session, current, transition: () => generation++ };
  }

  function enterDays(f: ReturnType<typeof setup>, section: string, value: string) {
    const input: HTMLInputElement = f.fixture.nativeElement.querySelector(`${section} hmdm-text-input input`);
    input.value = value;
    input.dispatchEvent(new Event('input', { bubbles: true }));
    f.fixture.detectChanges();
  }

  it('saves newly entered and edited retention days from the real input as numeric JSON', () => {
    const f = setup(true, true, true);
    f.http.expectOne(url).flush({ status: 'OK', data: { autoCleanup: false, retentionDays: null } });
    f.fixture.detectChanges();
    f.fixture.nativeElement.querySelector('mat-checkbox input').click();
    f.fixture.detectChanges();

    for (const [entered, expected] of [['7', 7], ['2147483647', 2147483647]] as const) {
      enterDays(f, '.retention-form', entered);
      expect(f.page.formGroup.getRawValue().retentionDays).toBe(entered);
      const save: HTMLButtonElement = f.fixture.nativeElement.querySelector('button[type="submit"]');
      expect(save.disabled).toBeFalse();
      save.click();
      const request = f.http.expectOne((r) => r.method === 'PUT' && r.url === url);
      expect(request.request.serializeBody()).toBe(JSON.stringify({ autoCleanup: true, retentionDays: expected }));
      request.flush({ status: 'OK' });
      f.fixture.detectChanges();
    }
    f.fixture.destroy(); f.http.verify();
  });

  it('can disable cleanup even after entering invalid days', () => {
    const f = setup();
    f.http.expectOne(url).flush({ status: 'OK', data: { autoCleanup: true, retentionDays: 7 } });
    f.page.formGroup.setValue({ autoCleanup: false, retentionDays: '1.5' });
    f.page.onSave();
    const save = f.http.expectOne(r => r.method === 'PUT');
    expect(save.request.body).toEqual({ autoCleanup: false, retentionDays: null });
    save.flush({ status: 'OK' });
    f.fixture.destroy(); f.http.verify();
  });

  it('purges using days edited through the real input and shows numeric days in confirmation', () => {
    const f = setup(true, true, true);
    f.http.expectOne(url).flush({ status: 'OK', data: { autoCleanup: false, retentionDays: null } });
    f.fixture.detectChanges();
    const open = spyOn(TestBed.inject(MatDialog), 'open').and.callThrough();
    enterDays(f, '.manual-cleanup', '14');
    expect(f.page.purgeControl.value).toBe('14');
    f.fixture.nativeElement.querySelector('.manual-cleanup button').click();
    expect(open).toHaveBeenCalledWith(jasmine.anything(), jasmine.objectContaining({
      data: jasmine.objectContaining({ params: { days: 14 } }),
    }));
    f.http.expectOne((r) => r.method === 'POST' && r.url.endsWith('/purge/14'))
      .flush({ status: 'OK', data: { deletedCount: 1, limitReached: false } });
    f.fixture.destroy(); f.http.verify();
  });

  it('rejects blank, zero, negative, fractional, nonfinite and out-of-range DOM entries', () => {
    const f = setup(true, true, true);
    f.http.expectOne(url).flush({ status: 'OK', data: { autoCleanup: true, retentionDays: 7 } });
    f.fixture.detectChanges();
    const open = spyOn(TestBed.inject(MatDialog), 'open').and.callThrough();
    for (const value of ['', '0', '-1', '1.5', '1e309', '2147483648', 'invalid']) {
      enterDays(f, '.retention-form', value);
      enterDays(f, '.manual-cleanup', value);
      expect(f.page.purgeControl.invalid).withContext(value).toBeTrue();
      expect(f.page.formGroup.invalid).withContext(value).toBeTrue();
      expect(f.fixture.nativeElement.querySelector('button[type="submit"]').disabled).withContext(value).toBeTrue();
      // Exercise submission guards even when the UI disables the action.
      f.page.onSave(); f.page.onPurge();
      f.http.expectNone((r) => r.method === 'PUT' || r.method === 'POST');
    }
    expect(open).not.toHaveBeenCalled();
    f.fixture.destroy(); f.http.verify();
  });

  it('rejects null, whitespace and nonfinite model values without sending mutations', () => {
    const f = setup();
    f.http.expectOne(url).flush({ status: 'OK', data: { autoCleanup: true, retentionDays: 7 } });
    for (const value of [null, '   ', NaN, Infinity, -Infinity]) {
      f.page.formGroup.controls.retentionDays.setValue(value as any);
      f.page.purgeControl.setValue(value as any);
      expect(f.page.purgeControl.invalid).withContext(String(value)).toBeTrue();
      expect(f.page.formGroup.invalid).withContext(String(value)).toBeTrue();
      f.page.onSave(); f.page.onPurge();
      f.http.expectNone((r) => r.method === 'PUT' || r.method === 'POST');
    }
    f.fixture.destroy(); f.http.verify();
  });

  it('loads off/null, validates enabled days and retains edits after an application save failure', () => {
    const f = setup();
    f.http.expectOne(url).flush({ status: 'OK', data: { autoCleanup: false, retentionDays: null } });
    expect(f.page.formGroup.getRawValue()).toEqual({ autoCleanup: false, retentionDays: null });
    f.page.formGroup.patchValue({ autoCleanup: true }); f.page.onSave();
    f.http.expectNone((r) => r.method === 'PUT');
    f.page.formGroup.patchValue({ retentionDays: 7 }); f.page.onSave();
    f.http.expectOne((r) => r.method === 'PUT' && r.url === url).flush({ status: 'ERROR' });
    expect(f.page.formGroup.getRawValue().retentionDays).toBe(7);
    expect(f.snack.success).not.toHaveBeenCalled();
    f.fixture.destroy(); f.http.verify();
  });

  it('blocks mutations without a host identity provider', () => {
    const f = setup(false);
    f.page.onSave(); f.page.onPurge();
    f.http.expectNone((r) => r.method === 'PUT' || r.method === 'POST');
    expect(f.page.canConfigure()).toBeFalse();
    f.fixture.destroy(); f.http.verify();
  });

  it('shows actual cleanup counts and clears pending state after an empty reply', () => {
    const f = setup();
    f.http.expectOne(url).flush({ status: 'OK', data: { autoCleanup: false, retentionDays: null } });
    f.page.onPurge();
    f.http.expectOne((r) => r.method === 'POST' && r.url.endsWith('/purge/7'))
      .flush({ status: 'OK', data: { deletedCount: 50000, limitReached: true } });
    expect(f.snack.success).not.toHaveBeenCalled();
    expect(f.snack.warning).toHaveBeenCalledWith('plugin.push.settings.cleanup.limit', { count: 50000 });
    f.snack.warning.calls.reset();
    f.page.onPurge();
    f.http.expectOne((r) => r.method === 'POST').flush(null);
    expect(f.page.isSaving()).toBeFalse();
    expect(f.snack.success).not.toHaveBeenCalled();
    expect(f.snack.warning).not.toHaveBeenCalled();
    f.fixture.destroy(); f.http.verify();
  });

  it('ignores a late save after transition starts and reloads on a same-user tenant switch', () => {
    const f = setup();
    f.http.expectOne(url).flush({ status: 'OK', data: { autoCleanup: false, retentionDays: null } });
    f.page.onSave(); const pending = f.http.expectOne((r) => r.method === 'PUT');
    f.transition(); pending.flush({ status: 'OK' });
    expect(f.snack.success).not.toHaveBeenCalled();
    f.current.set({ userId: 42, customerId: 20, unrestrictedDevices: true });
    f.session.set(Symbol()); TestBed.tick();
    f.http.expectOne(url).flush({ status: 'OK', data: { autoCleanup: true, retentionDays: 30 } });
    expect(f.page.formGroup.getRawValue().retentionDays).toBe(30);
    f.fixture.destroy(); f.http.verify();
  });

  it('cancels a cleanup subscription when its page is destroyed', () => {
    const f = setup();
    f.http.expectOne(url).flush({ status: 'OK', data: { autoCleanup: false, retentionDays: null } });
    f.page.onPurge();
    const request = f.http.expectOne((r) => r.method === 'POST');
    f.fixture.destroy();
    expect(request.cancelled).toBeTrue();
    f.http.verify();
  });

  it('blocks a second cleanup while confirmation is pending', () => {
    const f = setup();
    f.http.expectOne(url).flush({ status: 'OK', data: { autoCleanup: false, retentionDays: null } });
    // One pending confirmation owns the action until it is cancelled or its request finishes.
    const confirmation = new Subject<boolean>();
    const open = spyOn(TestBed.inject(MatDialog), 'open').and.returnValue(
      { afterClosed: () => confirmation } as any);
    f.page.onPurge(); f.page.onPurge();
    expect(open).toHaveBeenCalledTimes(1);
    confirmation.next(true);
    const requests = f.http.match((r) => r.method === 'POST');
    expect(requests.length).toBe(1);
    requests.forEach((r) => r.flush({ status: 'OK', data: { deletedCount: 0, limitReached: false } }));
    f.fixture.destroy(); f.http.verify();
  });

  it('keeps restricted users read-only for policy but preserves their confirmed manual cleanup', () => {
    const f = setup(true, false);
    f.http.expectOne(url).flush({ status: 'OK', data: { autoCleanup: false, retentionDays: null } });
    expect(f.page.canConfigure()).toBeFalse();
    f.page.onSave(); f.http.expectNone((r) => r.method === 'PUT');
    f.page.onPurge();
    f.http.expectOne((r) => r.method === 'POST').flush({ status: 'ERROR',
      data: { deletedCount: 500, limitReached: false, partialProgress: true } });
    expect(f.snack.success).not.toHaveBeenCalled();
    expect(f.snack.warning).toHaveBeenCalledWith('plugin.push.settings.cleanup.partial', { count: 500 });
    f.fixture.destroy(); f.http.verify();
  });

  it('blocks all mutations on load failure and ignores late reads after logout', () => {
    const f = setup();
    const open = spyOn(TestBed.inject(MatDialog), 'open').and.callThrough();
    f.http.expectOne(url).flush({ status: 'ERROR' });
    f.page.onSave(); f.page.onPurge();
    f.http.expectNone((r) => r.method === 'PUT' || r.method === 'POST');
    expect(open).not.toHaveBeenCalled();
    f.page.fetchSettings();
    const read = f.http.expectOne(url);
    f.transition(); f.session.set(null); f.current.set(null);
    read.flush({ status: 'OK', data: { autoCleanup: true, retentionDays: 7 } });
    expect(f.page.isLoaded()).toBeFalse();
    f.fixture.destroy(); f.http.verify();
  });

  it('only retries through the host when identity ownership is unavailable', () => {
    const f = setup();
    f.http.expectOne(url).flush({ status: 'OK', data: { autoCleanup: false, retentionDays: null } });
    const identity = TestBed.inject(PLUGIN_IDENTITY);
    spyOn(identity, 'captureIdentity').and.returnValue(() => false);
    const reload = jasmine.createSpy('reload');
    const view = spyOnProperty(document, 'defaultView', 'get').and.returnValue({ location: { reload } } as any);
    f.page.fetchSettings();
    expect(reload).not.toHaveBeenCalled();
    f.page.fetchSettings(true);
    expect(reload).toHaveBeenCalledTimes(1);
    view.and.callThrough();
    f.http.expectNone(url);
    f.fixture.destroy(); f.http.verify();
  });

  it('cancels obsolete mutations on a tenant switch and makes an invalidated page reloadable', () => {
    const f = setup();
    f.http.expectOne(url).flush({ status: 'OK', data: { autoCleanup: false, retentionDays: null } });
    f.page.onPurge(); const obsolete = f.http.expectOne((r) => r.method === 'POST');
    f.current.set({ userId: 42, customerId: 20, unrestrictedDevices: true });
    f.session.set(Symbol()); TestBed.tick();
    expect(obsolete.cancelled).toBeTrue();
    f.http.expectOne(url).flush({ status: 'OK', data: { autoCleanup: false, retentionDays: null } });
    f.transition(); f.page.onSave();
    expect(f.page.isLoaded()).toBeFalse();
    f.http.expectNone((r) => r.method === 'PUT');
    f.fixture.destroy(); f.http.verify();
  });
});
