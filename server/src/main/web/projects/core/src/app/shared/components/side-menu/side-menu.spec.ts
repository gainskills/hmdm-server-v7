import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { provideTranslateService } from '@ngx-translate/core';
import { RebrandingService } from 'hmdm-ui-kit';
import { of } from 'rxjs';
import { LicenseService } from '../../../auth/services/license.service';
import { AuthService } from '../../services/auth.service';
import { PluginsStateService } from '../../services/plugins-state.service';
import { SideMenu } from './side-menu';

it('keeps Settings expanded when fresh plugin availability rebuilds the menu', () => {
  const availablePluginIdentifiers = signal(new Set<string>());
  TestBed.configureTestingModule({
    imports: [SideMenu],
    providers: [
      provideRouter([]),
      provideTranslateService(),
      { provide: AuthService, useValue: { currentUser: () => ({ id: 7 }), hasPermission: () => true } },
      { provide: RebrandingService, useValue: { rebranding: () => ({ appName: 'Test MDM' }) } },
      { provide: LicenseService, useValue: { pluginLicenses: signal({}), getValidPluginLicenses: () => of({}) } },
      { provide: PluginsStateService, useValue: { availablePluginIdentifiers, loadForUser: () => of(new Set()) } },
    ],
  });

  const fixture = TestBed.createComponent(SideMenu);
  const menu: HTMLElement = fixture.nativeElement;
  const settings = () => Array.from(menu.querySelectorAll<HTMLElement>('mat-tree-node'))
    .find((node) => node.textContent?.includes('menu.settings'))!;
  fixture.detectChanges();
  const pluginsVisible = () => menu.textContent?.includes('tab.plugins');
  settings().click();
  fixture.detectChanges();
  expect(pluginsVisible()).toBeTrue();

  availablePluginIdentifiers.set(new Set(['audit']));
  fixture.detectChanges();
  expect(pluginsVisible()).toBeTrue();
});
