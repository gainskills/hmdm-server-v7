import { Component, inject, ChangeDetectionStrategy } from '@angular/core';
import { TranslatePipe } from '@ngx-translate/core';
import { Chart } from 'hmdm-ui-kit';
import {
  DOUGHNUT_CHART_OPTIONS,
  LINE_CHART_OPTIONS,
  STACKED_BAR_CHART_OPTIONS,
} from '../../const/stacked-bar-chart-options';
import { DashboardFacadeService } from '../../services/dashboard-facade.service';

@Component({
  selector: 'core-dashboard',
  templateUrl: './dashboard.html',
  styleUrl: './dashboard.scss',
  imports: [TranslatePipe, Chart],
  changeDetection: ChangeDetectionStrategy.OnPush,
  providers: [DashboardFacadeService],
})
export class Dashboard {
  dashboardFacadeService = inject(DashboardFacadeService);
  options = STACKED_BAR_CHART_OPTIONS;
  lineOptions = LINE_CHART_OPTIONS;
  doughnutOptions = DOUGHNUT_CHART_OPTIONS;
}
