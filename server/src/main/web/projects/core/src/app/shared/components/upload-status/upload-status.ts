import { Component, input, ChangeDetectionStrategy } from '@angular/core';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { MatIconModule, TranslatePipe } from 'hmdm-ui-kit';
import { TUploadStatus } from '../../types/upload-status.type';

// Upload progress bar and result label, shared by the file upload forms
@Component({
  selector: 'core-upload-status',
  templateUrl: './upload-status.html',
  styleUrl: './upload-status.scss',
  changeDetection: ChangeDetectionStrategy.Eager,
  imports: [MatProgressBarModule, MatIconModule, TranslatePipe],
})
export class UploadStatusComponent {
  status = input.required<TUploadStatus>();
  progress = input<number | null>(null);
}
