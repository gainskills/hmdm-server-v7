import { Component, signal } from '@angular/core';
import { MatTabsModule } from '@angular/material/tabs';
import { TestBed } from '@angular/core/testing';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { provideRouter, Router } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';
import { RebrandingService } from 'hmdm-ui-kit';
import { of } from 'rxjs';
import { LicenseService } from '../auth/services/license.service';
import { AuthService } from './services/auth.service';

@Component({
  imports: [MatTabsModule],
  styleUrls: ['../configurations/pages/configuration-details/configuration-details.scss'],
  template: `
    <div class="details scroll-content">
      <nav class="details-breadcrumb"><a class="details-breadcrumb-link">Configurations</a></nav>
      <mat-tab-group class="details-tabs scroll-content">
        <mat-tab label="Settings"><div style="height:800px">Configuration fields</div></mat-tab>
      </mat-tab-group>
      <div class="details-bottom"><button>Cancel</button><button>Save</button></div>
    </div>
  `,
})
class ConfigurationLayout {}

describe('Configuration editor layout', () => {
  it('keeps footer actions within a narrow bounded editor and the breadcrumb visible', async () => {
    TestBed.configureTestingModule({
      imports: [ConfigurationLayout], providers: [provideNoopAnimations()],
    });
    const fixture = TestBed.createComponent(ConfigurationLayout);
    const host = fixture.nativeElement as HTMLElement;
    host.style.cssText = 'width:320px;height:320px';
    fixture.detectChanges();
    await fixture.whenStable();
    const bounds = host.getBoundingClientRect();
    const footer = host.querySelector('.details-bottom')!.getBoundingClientRect();
    expect(footer.right).toBeLessThanOrEqual(bounds.right + 1);
    expect(footer.bottom).toBeLessThanOrEqual(bounds.bottom + 1);
    expect(host.querySelector('nav')!.getBoundingClientRect().height).toBeGreaterThan(0);
    expect(host.querySelector('button')!.getBoundingClientRect().height).toBeGreaterThan(0);
  });
});

describe('Console visual compatibility', () => {
  let SideMenu: typeof import('./components/side-menu/side-menu').SideMenu;
  let menu: typeof import('./const/side-menu-tree.const').SIDE_MENU_TREE;
  let originalMenu: typeof menu;
  const originalPlugins = (window as any).__DYNPLUGINS__;
  const brand = 'CustomerCompanyWithAVeryLongUnbrokenApplicationName';

  beforeAll(async () => {
    (window as any).__DYNPLUGINS__ = [];
    SideMenu = (await import('./components/side-menu/side-menu')).SideMenu;
    menu = (await import('./const/side-menu-tree.const')).SIDE_MENU_TREE;
    originalMenu = [...menu];
  });
  afterAll(() => (window as any).__DYNPLUGINS__ = originalPlugins);
  beforeEach(() => {
    menu.splice(0, menu.length,
      { name: 'Licensed plugin', route: 'plugins/licensed', pluginName: 'licensed' } as any,
      { name: 'Locked plugin', route: 'plugins/locked', pluginName: 'locked' } as any,
    );
    TestBed.configureTestingModule({
      imports: [SideMenu, TranslateModule.forRoot()],
      providers: [
        provideRouter([]), provideNoopAnimations(),
        { provide: AuthService, useValue: { currentUser: signal({ id: 1, superAdmin: true }), hasPermission: () => true } },
        { provide: RebrandingService, useValue: { rebranding: signal({ appName: brand }) } },
        { provide: LicenseService, useValue: {
          pluginLicenses: signal({ licensed: true, locked: false }),
          getValidPluginLicenses: () => of({ licensed: true, locked: false }),
        } },
      ],
    });
  });
  afterEach(() => menu.splice(0, menu.length, ...originalMenu));

  it('keeps rebranding, plugin entries and locked-license navigation', () => {
    const fixture = TestBed.createComponent(SideMenu);
    const navigate = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('.menu-title').textContent).toContain(brand);
    expect(fixture.nativeElement.querySelector('.menu-logo').getAttribute('src')).toContain('rest/public/brand/logo');
    const nodes = [...fixture.nativeElement.querySelectorAll('mat-tree-node')] as HTMLElement[];
    expect(nodes.length).toBe(2);
    expect(nodes[0].textContent).toContain('Licensed plugin');
    expect(nodes[1].classList.contains('node-locked')).toBeTrue();
    nodes[1].click();
    expect(navigate).toHaveBeenCalledWith(['/home/licenses']);
  });

  it('keeps a long customer brand within the narrow navigation rail', () => {
    const fixture = TestBed.createComponent(SideMenu);
    const host = fixture.nativeElement as HTMLElement;
    host.style.cssText = 'display:block;width:208px';
    fixture.detectChanges();
    const top = host.querySelector('.menu-top') as HTMLElement;
    expect(top.scrollWidth).toBeLessThanOrEqual(top.clientWidth + 1);
  });
});
