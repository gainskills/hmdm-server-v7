import { BreakpointObserver } from '@angular/cdk/layout';
import { Component, computed, inject, ChangeDetectionStrategy } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatMenuModule } from '@angular/material/menu';
import { MatTooltip } from '@angular/material/tooltip';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { BaseCellRenderer } from 'hmdm-ui-kit';
import { HasPermissionDirective } from '../../../shared/directives/has-permission.directive';
import { AuthService } from '../../../shared/services/auth.service';
import { PluginsStateService } from '../../../shared/services/plugins-state.service';
import { QrFacadeService } from '../../../shared/services/qr-facade.service';
import { DevicesTableService } from '../../services/devices-table.service';
import { TDevice } from '../../types/device.type';

@Component({
  selector: 'core-actions-cell',
  imports: [
    MatIconModule,
    MatButtonModule,
    MatMenuModule,
    TranslatePipe,
    HasPermissionDirective,
    MatTooltip,
  ],
  templateUrl: './actions-cell.html',
  changeDetection: ChangeDetectionStrategy.Eager,
  styleUrl: './actions-cell.scss',
})
export class ActionsCell extends BaseCellRenderer<TDevice, null> {
  protected readonly breakpoints = inject(BreakpointObserver);
  private readonly deviceTableService = inject(DevicesTableService);
  private readonly qrFacadeService = inject(QrFacadeService);
  private readonly router = inject(Router);
  private readonly authService = inject(AuthService);
  private readonly pluginsState = inject(PluginsStateService);

  readonly plugins = computed(() =>
    this.pluginsState
      .availableDevicePlugins()
      .filter(
        (plugin) =>
          (!plugin.functionsPermission ||
            this.authService.hasPermission(plugin.functionsPermission)) &&
          (!plugin.deviceFunctionsPermission ||
            this.authService.hasPermission(plugin.deviceFunctionsPermission)),
      ),
  );

  onDeleteClick(): void {
    this.deviceTableService.openDeleteConfirmDialog(this.params().data);
  }

  onQrCodeClick(): void {
    this.qrFacadeService.openQrCodeDialog({
      qrCodeKey: this.params().data.configuration.qrCodeKey!,
      deviceId: this.params().data.number,
    });
  }

  onEditClick(): void {
    this.deviceTableService.openEditDialog(this.params().data);
  }

  onAppSettingsClick(): void {
    this.deviceTableService.openAppSettingsDialog(this.params().data);
  }

  onPluginClick(identifier: string) {
    this.router.navigate(['home', 'plugins', identifier], {
      queryParams: { deviceNumber: this.params().data.number },
    });
  }

  isQrCodeDisabled(): boolean {
    return !this.params().data.configuration.qrCodeKey;
  }
}
