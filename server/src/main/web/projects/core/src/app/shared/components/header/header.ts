import { Component, computed, inject, output, ChangeDetectionStrategy } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatToolbarModule } from '@angular/material/toolbar';
import { NavigationEnd, Router, RouterLink } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { filter, map, startWith } from 'rxjs';
import { SIDE_MENU_TREE } from '../../const/side-menu-tree.const';
import { TSideMenuNode } from '../../types/side-menu-node.type';
import { User } from '../user/user';
import { ConfigurationDetailsFacadeService } from '../../../configurations/services/configuration-details-facade.service';

type TBreadcrumbItem = {
  label: string;
  route?: string;
  queryParams?: Record<string, string>;
  raw?: boolean;
};

@Component({
  selector: 'core-header',
  templateUrl: './header.html',
  styleUrl: './header.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatToolbarModule, MatButtonModule, MatIconModule, RouterLink, TranslatePipe, User],
})
export class Header {
  private readonly router = inject(Router);
  private readonly configurationDetailsFacade = inject(ConfigurationDetailsFacadeService);
  toggleMenu = output<void>();

  private readonly currentUrl = toSignal(
    this.router.events.pipe(
      filter((event): event is NavigationEnd => event instanceof NavigationEnd),
      map((event) => event.urlAfterRedirects),
      startWith(this.router.url),
    ),
    { initialValue: this.router.url },
  );

  readonly breadcrumbs = computed<TBreadcrumbItem[]>(() => {
    const rawUrl = this.currentUrl();
    const cleanUrl = rawUrl.split('?')[0].split('#')[0];
    const queryParams = this.router.parseUrl(rawUrl).queryParams;
    return this.resolveBreadcrumbs(cleanUrl, queryParams);
  });

  onMenuButtonClick(): void {
    this.toggleMenu.emit();
  }

  private resolveBreadcrumbs(
    url: string,
    queryParams: Record<string, string> = {},
  ): TBreadcrumbItem[] {
    if (url.startsWith('/home/profile')) {
      return [{ label: 'menu.profile' }];
    }
    if (url.startsWith('/home/licenses')) {
      return [{ label: 'menu.licenses' }];
    }
    if (url.startsWith('/home/updates')) {
      return [{ label: 'menu.updates' }];
    }
    if (/^\/home\/applications\/[^/]+\/versions/.test(url)) {
      return [
        { label: 'tab.applications', route: '/home/applications' },
        { label: 'breadcrumb.application.versions' },
      ];
    }
    if (url.startsWith('/home/configurations/details')) {
      const crumbs: TBreadcrumbItem[] = [
        { label: 'tab.configurations', route: '/home/configurations' },
        { label: 'breadcrumb.config.details' },
      ];
      const configName = this.configurationDetailsFacade.currentConfiguration()?.name?.trim();
      if (configName) {
        crumbs.push({ label: configName, raw: true });
      }
      return crumbs;
    }

    const deviceInfoDynamicMatch = url.match(/^\/home\/plugins\/deviceinfo\/dynamic\/([^/]+)/);
    if (deviceInfoDynamicMatch) {
      const deviceName = this.safeDecode(deviceInfoDynamicMatch[1]);
      return [
        { label: 'tab.devices', route: '/home/devices' },
        {
          label: 'plugin.deviceinfo.localization.key.name',
          route: '/home/plugins/deviceinfo',
          queryParams: { deviceNumber: deviceName },
        },
        { label: deviceName, raw: true },
        { label: 'plugin.deviceinfo.dynamic.tab.title' },
      ];
    }

    if (
      (url === '/home/plugins/deviceinfo' || url.startsWith('/home/plugins/deviceinfo/main')) &&
      queryParams['deviceNumber']
    ) {
      return [
        { label: 'tab.devices', route: '/home/devices' },
        { label: 'plugin.deviceinfo.localization.key.name' },
        { label: queryParams['deviceNumber'], raw: true },
      ];
    }

    const trail = this.findInMenu(SIDE_MENU_TREE, url);
    if (trail) {
      return trail;
    }

    // Fallback for plugin sub-routes (e.g. /home/deviceinfo/dynamic/...)
    const dynamicPlugins: any[] = (window as any).__DYNPLUGINS__ ?? [];
    for (const plugin of dynamicPlugins) {
      const base = `/home/${plugin.path}`;
      if (url.startsWith(base)) {
        return [
          { label: 'menu.functions' },
          { label: plugin.nameLocalizationKey, route: base },
        ];
      }
    }

    return [];
  }

  private safeDecode(value: string): string {
    try {
      return decodeURIComponent(value);
    } catch {
      return value;
    }
  }

  private findInMenu(nodes: TSideMenuNode[], url: string): TBreadcrumbItem[] | null {
    for (const node of nodes) {
      if (node.route) {
        const fullRoute = node.route.startsWith('/') ? node.route : `/home/${node.route}`;
        const matches = node.opts?.['exact']
          ? url === fullRoute
          : url === fullRoute || url.startsWith(`${fullRoute}/`);
        if (matches) {
          return [{ label: node.name, route: fullRoute }];
        }
      }

      if (node.children?.length) {
        const childTrail = this.findInMenu(node.children, url);
        if (childTrail) {
          return [{ label: node.name }, ...childTrail];
        }
      }
    }
    return null;
  }
}
