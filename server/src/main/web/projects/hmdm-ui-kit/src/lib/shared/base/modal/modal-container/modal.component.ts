import { NgComponentOutlet } from '@angular/common';
import {
  Component,
  HostListener,
  InjectionToken,
  Injector,
  OnDestroy,
  OnInit,
  ChangeDetectionStrategy,
} from '@angular/core';
import { ModalRef } from 'app/shared/base/modal/modal-ref';
import { ModalService } from 'app/shared/services/modal/modal.service';
import { Subject, takeUntil } from 'rxjs';

export const MODAL_DATA = new InjectionToken<any>('MODAL_DATA');

@Component({
  selector: 'syncro-modal',
  imports: [NgComponentOutlet],
  templateUrl: './modal.component.html',
  changeDetection: ChangeDetectionStrategy.Eager,
  styleUrl: './modal.component.scss',
})
export class ModalComponent implements OnInit, OnDestroy {
  modalState: ModalRef<any>[] = [];
  modalInjectors: Injector[] = [];

  private $destroy = new Subject<void>();

  constructor(
    private modalService: ModalService,
    private injector: Injector,
  ) {}

  ngOnInit(): void {
    this.modalService
      .getModalState()
      .pipe(takeUntil(this.$destroy))
      .subscribe((modalState) => {
        if (modalState?.length) {
          this.modalInjectors = [];
          modalState.forEach((modal) => {
            this.modalInjectors.push(
              Injector.create({
                providers: [
                  {
                    provide: ModalRef,
                    useValue: modal,
                  },
                ],
                parent: this.injector,
              }),
            );
          });
        }

        this.modalState = modalState;
      });
  }

  @HostListener('document:keydown.escape')
  closeModal(index?: number): void {
    if (!index && index !== 0) {
      this.modalService.closeLastModal();
      return;
    }

    this.modalService.closeModal(this.modalState[index].id);
  }

  ngOnDestroy(): void {
    this.$destroy.next();
    this.$destroy.complete();
  }
}
