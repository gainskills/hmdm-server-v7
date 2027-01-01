import { Directive, input, InputSignal, OnDestroy, OnInit } from '@angular/core';
import { NgControl } from '@angular/forms';
import { debounceTime, Subject, takeUntil, tap } from 'rxjs';

@Directive({
  selector: '[hmdmPersistControl]',
})
export class PersistControlDirective implements OnInit, OnDestroy {
  hmdmPersistControl: InputSignal<string> = input.required();

  private destroy$ = new Subject<void>();
  private storageKey = '';
  private pendingValue: { value: unknown } | null = null;

  constructor(private ngControl: NgControl) {}

  ngOnInit(): void {
    if (!this.hmdmPersistControl()) {
      console.warn('hmdmPersistControl directive requires a storage key');
      return;
    }

    this.storageKey = `form_control_${this.hmdmPersistControl()}`;

    const savedValue = localStorage.getItem(this.storageKey);
    if (savedValue !== null) {
      try {
        const parsedValue = JSON.parse(savedValue);
        this.ngControl.control?.setValue(parsedValue);
      } catch (e) {
        this.ngControl.control?.setValue(savedValue);
      }
    }

    this.ngControl.control?.valueChanges
      .pipe(
        tap((value) => {
          this.pendingValue = { value };
        }),
        debounceTime(300),
        takeUntil(this.destroy$),
      )
      .subscribe((value) => {
        this.pendingValue = null;
        this.persist(value);
      });
  }

  ngOnDestroy(): void {
    if (this.pendingValue !== null) {
      const { value } = this.pendingValue;
      this.pendingValue = null;
      this.persist(value);
    }
    this.destroy$.next();
    this.destroy$.complete();
  }

  private persist(value: unknown): void {
    try {
      localStorage.setItem(this.storageKey, JSON.stringify(value));
    } catch (e) {
      console.error('Failed to save control value to localStorage', e);
    }
  }
}
