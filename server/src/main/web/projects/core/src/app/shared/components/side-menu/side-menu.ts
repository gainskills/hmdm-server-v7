import { Component, computed, effect, inject, ChangeDetectionStrategy } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import { MatDividerModule } from '@angular/material/divider';
import { MatIconModule } from '@angular/material/icon';
import { MatTreeModule } from '@angular/material/tree';
import { NavigationEnd, Router, RouterLink } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { RebrandingService } from 'hmdm-ui-kit';
import { filter, map, startWith, take } from 'rxjs';
import { SIDE_MENU_TREE } from '../../const/side-menu-tree.const';
import { AuthService } from '../../services/auth.service';
import { PluginsStateService } from '../../services/plugins-state.service';
import { TSideMenuNode } from '../../types/side-menu-node.type';
import { environment } from '../../../../environments/environment';
import { LicenseService } from '../../../auth/services/license.service';

type TSideMenuNodeExtended = TSideMenuNode & {
  isLocked?: boolean;
  pluginName?: string;
};

@Component({
  selector: 'core-side-menu',
  imports: [
    MatTreeModule,
    MatIconModule,
    MatButtonModule,
    RouterLink,
    MatDividerModule,
    TranslatePipe,
  ],
  templateUrl: './side-menu.html',
  changeDetection: ChangeDetectionStrategy.Eager,
  styleUrl: './side-menu.scss',
})
export class SideMenu {
  private readonly authService = inject(AuthService);
  private readonly rebrandingService = inject(RebrandingService);
  private readonly licenseService = inject(LicenseService);
  private readonly pluginsStateService = inject(PluginsStateService);
  private readonly router = inject(Router);

  readonly rebranding = this.rebrandingService.rebranding;
  readonly logoUrl = `${environment.baseApiUrl}rest/public/brand/logo`;
  private readonly pluginLicenses = this.licenseService.pluginLicenses;
  private readonly availablePlugins = this.pluginsStateService.availablePluginIdentifiers;
  private readonly currentUrl = toSignal(
    this.router.events.pipe(
      filter((event): event is NavigationEnd => event instanceof NavigationEnd),
      map((event) => event.urlAfterRedirects),
      startWith(this.router.url),
    ),
    { initialValue: this.router.url },
  );

  private readonly hasLicensePermission = computed(() => {
    const user = this.authService.currentUser();
    return Boolean(
      user?.superAdmin || (user?.singleCustomer && this.authService.hasPermission('settings')),
    );
  });

  readonly dataSource = computed<TSideMenuNode[]>(() => {
    const user = this.authService.currentUser();
    this.pluginLicenses();
    this.availablePlugins();
    if (!user) {
      return [];
    }
    return this.filterMenuTree(SIDE_MENU_TREE);
  });

  private lastUserKey: string | null = null;

  constructor() {
    effect(() => {
      const user = this.authService.currentUser();
      const userKey = user ? `${user.customerId}:${user.id}` : null;
      if (userKey === this.lastUserKey) {
        return;
      }
      this.lastUserKey = userKey;

      if (user) {
        this.pluginsStateService.loadForUser(user.id).pipe(take(1)).subscribe();
        this.licenseService.getValidPluginLicenses().pipe(take(1)).subscribe();
      } else {
        this.pluginsStateService.reset();
      }
    });
  }

  childrenAccessor = (node: TSideMenuNode) => node.children ?? [];

  readonly expansionKey = (node: TSideMenuNode) => node.route ?? node.name;

  hasChild = (_: number, node: TSideMenuNode) => !!node.children && node.children.length > 0;

  isNodeActive(node: TSideMenuNodeExtended): boolean {
    if (!node.route || node.isLocked) {
      return false;
    }

    const url = this.currentUrl().split('?')[0].split('#')[0];
    const fullRoute = node.route.startsWith('/') ? node.route : `/home/${node.route}`;

    if (node.pluginName && !fullRoute.endsWith('/settings')) {
      return (
        url === fullRoute ||
        (url.startsWith(`${fullRoute}/`) && !url.startsWith(`${fullRoute}/settings`))
      );
    }

    if (node.opts?.['exact']) {
      return url === fullRoute;
    }

    return url === fullRoute || url.startsWith(`${fullRoute}/`);
  }

  private filterMenuTree(nodes: TSideMenuNodeExtended[]): TSideMenuNodeExtended[] {
    const licenses = this.pluginLicenses();
    const available = this.availablePlugins();

    return nodes
      .filter((node) => {
        if (node.pluginName && !available?.has(node.pluginName)) {
          return false;
        }
        if (node.permission) {
          return this.authService.hasPermission(node.permission);
        }
        return true;
      })
      .map((node) => {
        let isLocked = false;
        if (node.pluginName) {
          isLocked = licenses[node.pluginName] === false;
        }

        if (node.children) {
          return {
            ...node,
            isLocked,
            children: this.filterMenuTree(node.children),
          };
        }
        return { ...node, isLocked };
      })
      .filter((node) => !node.children || node.children.length > 0);
  }

  onPluginClick(event: MouseEvent, node: TSideMenuNodeExtended) {
    if (node.isLocked) {
      event.preventDefault();
      event.stopPropagation();

      if (this.hasLicensePermission()) {
        this.router.navigate(['/home/licenses']);
      }
    }
  }
}
