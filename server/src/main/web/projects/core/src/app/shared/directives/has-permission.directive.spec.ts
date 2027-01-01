import { Component, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { AuthService } from '../services/auth.service';
import { HasPermissionDirective } from './has-permission.directive';

@Component({
  imports: [HasPermissionDirective],
  template: '<span *hmdmHasPermission="permission()" class="action">Edit</span>',
})
class PermissionHost {
  permission = signal('edit_devices');
}

describe('HasPermissionDirective', () => {
  it('keeps one view across identity refreshes, revocation and regranting', () => {
    const permissions = signal(['edit_devices']);
    TestBed.configureTestingModule({
      imports: [PermissionHost],
      providers: [{
        provide: AuthService,
        useValue: { hasPermission: (permission: string) => permissions().includes(permission) },
      }],
    });
    const fixture = TestBed.createComponent(PermissionHost);
    const count = () => fixture.nativeElement.querySelectorAll('.action').length;

    fixture.detectChanges();
    expect(count()).toBe(1);
    permissions.set(['edit_devices']);
    fixture.detectChanges();
    expect(count()).toBe(1);
    permissions.set([]);
    fixture.detectChanges();
    expect(count()).toBe(0);
    permissions.set(['edit_devices']);
    fixture.detectChanges();
    expect(count()).toBe(1);
    fixture.componentInstance.permission.set('settings');
    fixture.detectChanges();
    expect(count()).toBe(0);
    permissions.set(['settings']);
    fixture.detectChanges();
    expect(count()).toBe(1);
    fixture.componentInstance.permission.set('edit_devices');
    fixture.detectChanges();
    expect(count()).toBe(0);
  });
});
