import {
  Component,
  HostListener,
  inject,
  OnDestroy,
  OnInit,
  ChangeDetectionStrategy,
} from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatTabsModule } from '@angular/material/tabs';
import { TranslatePipe } from '@ngx-translate/core';
import { BaseComponent } from 'hmdm-ui-kit';
import { ConfigurationDetailsFacadeService } from '../../services/configuration-details-facade.service';
import { ConfigurationAppSettings } from '../configuration-app-settings/configuration-app-settings';
import { ConfigurationApp } from '../configuration-app/configuration-app';
import { ConfigurationCommon } from '../configuration-common/configuration-common';
import { ConfigurationDesign } from '../configuration-design/configuration-design';
import { ConfigurationFiles } from '../configuration-files/configuration-files';
import { ConfigurationMdm } from '../configuration-mdm/configuration-mdm';
import { ActivatedRoute, Router } from '@angular/router';
import { ConfigurationAppsFacadeService } from '../../services/configuration-applications-facade.service';
import { APP_ACTION } from '../../const/app-action.const';

@Component({
  selector: 'core-configuration-details',
  templateUrl: './configuration-details.html',
  styleUrl: './configuration-details.scss',
  changeDetection: ChangeDetectionStrategy.Eager,
  imports: [
    MatTabsModule,
    TranslatePipe,
    ConfigurationCommon,
    ConfigurationDesign,
    ConfigurationApp,
    ConfigurationMdm,
    ConfigurationAppSettings,
    ConfigurationFiles,
    MatButtonModule,
  ],
})
export class ConfigurationDetails extends BaseComponent implements OnInit, OnDestroy {
  private readonly router: Router = inject(Router);
  private readonly route: ActivatedRoute = inject(ActivatedRoute);
  private readonly configurationDetailsFacadeService = inject(ConfigurationDetailsFacadeService);
  private readonly configurationAppsFacadeService = inject(ConfigurationAppsFacadeService);
  readonly detailsReady = this.configurationDetailsFacadeService.detailsReady;
  readonly applicationsReady = this.configurationAppsFacadeService.applicationsReady;
  readonly isSaving = this.configurationDetailsFacadeService.isSaving;
  readonly detailsLoadFailed = this.configurationDetailsFacadeService.loadFailed;
  readonly applicationsLoadFailed = this.configurationAppsFacadeService.loadFailed;

  @HostListener('window:beforeunload', ['$event'])
  onBeforeUnload(event: BeforeUnloadEvent): void {
    if (this.configurationDetailsFacadeService.hasUnsavedChanges()) {
      event.preventDefault();
    }
  }

  ngOnInit(): void {
    const id = Number.parseInt(this.route.snapshot.paramMap.get('configurationId') ?? '', 10);

    this.configurationDetailsFacadeService.setCurrentConfigurationId(
      Number.isNaN(id) ? null : id,
    );
  }

  override ngOnDestroy(): void {
    this.configurationDetailsFacadeService.setCurrentConfigurationId(null);
    super.ngOnDestroy();
  }

  onSave(): void {
    if (!this.detailsReady() || !this.applicationsReady() || this.isSaving()) return;
    // Applications with action 0 ("do not install" / "block") are not linked to the configuration
    const applications = this.configurationAppsFacadeService
      .applications()
      .filter((app) => app.action !== APP_ACTION.BLOCK);

    const config = this.configurationDetailsFacadeService.configurationId()
      ? this.configurationDetailsFacadeService.getUpdatedConfiguration()
      : this.configurationDetailsFacadeService.getNewConfiguration();

    if (!config || !this.configurationDetailsFacadeService.checkConfigConsistency(config)) {
      return;
    }

    this.configurationDetailsFacadeService.saveConfiguration({ ...config, applications });
  }

  onCancel(): void {
    this.router.navigate(['home', 'configurations']);
  }

  retryLoad(): void {
    this.configurationDetailsFacadeService.setCurrentConfigurationId(this.configurationDetailsFacadeService.configurationId());
  }
}
