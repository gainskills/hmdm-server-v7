import { Component, effect, inject, signal, ChangeDetectionStrategy } from '@angular/core';
import { FormControl, ReactiveFormsModule, Validators } from '@angular/forms';
import {
  LoaderDirective,
  MatButtonModule,
  MatCardModule,
  MatDividerModule,
  MatIconModule,
  SnackBarService,
  TextInputComponent,
  TranslatePipe,
} from 'hmdm-ui-kit';
import { finalize, take } from 'rxjs';
import { RulesTable } from '../../components/rules-table/rules-table';
import { RulesFacadeService } from '../../services/rules-facade.service';
import { SettingsService } from '../../services/settings.service';
import { RulesDialogService } from '../../services/rules-dialog.service';

@Component({
  selector: 'logs-settings',
  templateUrl: './settings.html',
  styleUrl: './settings.scss',
  changeDetection: ChangeDetectionStrategy.Eager,
  providers: [RulesFacadeService, RulesDialogService],
  imports: [
    MatCardModule,
    TextInputComponent,
    TranslatePipe,
    ReactiveFormsModule,
    MatButtonModule,
    RulesTable,
    MatIconModule,
    MatDividerModule,
    LoaderDirective,
  ],
})
export class Settings {
  private readonly settingsService = inject(SettingsService);
  private readonly rulesFacadeService = inject(RulesFacadeService);
  private readonly rulesDialogService = inject(RulesDialogService);
  private readonly snackBarService = inject(SnackBarService);

  preserveControl = new FormControl<number | null>({ value: null, disabled: true }, {
    validators: [Validators.required, Validators.min(1)],
  });
  isLoadingRules = this.rulesFacadeService.isLoadingRules;
  isSaving = signal(false);

  constructor() {
    effect(() => {
      const period = this.rulesFacadeService.logsPreservePeriod();
      if (period !== null) {
        this.preserveControl.setValue(period);
        this.preserveControl.enable();
      }
    });
  }

  onPreserve(): void {
    this.preserveControl.markAsTouched();
    if (!this.preserveControl.valid || this.isSaving()) {
      return;
    }

    const days = Number(this.preserveControl.value);
    this.isSaving.set(true);
    this.settingsService
      .preserveMessages(days)
      .pipe(
        take(1),
        finalize(() => this.isSaving.set(false)),
      )
      .subscribe((ok) => {
        if (ok) {
          this.rulesFacadeService.setLogsPreservePeriod(days);
          this.snackBarService.success('success.plugin.devicelog.settings.saved');
        }
      });
  }

  onNewRuleClick(): void {
    this.rulesDialogService.openNewRuleDialog();
  }
}
