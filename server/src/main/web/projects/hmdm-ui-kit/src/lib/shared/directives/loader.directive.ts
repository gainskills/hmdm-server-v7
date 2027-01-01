import {
  ApplicationRef,
  ComponentRef,
  createComponent,
  Directive,
  ElementRef,
  EnvironmentInjector,
  Input,
  OnChanges,
  OnDestroy,
  Renderer2,
  SimpleChanges,
} from '@angular/core';
import { MatProgressSpinner } from '@angular/material/progress-spinner';

@Directive({
  selector: '[hmdmLoader]',
})
export class LoaderDirective implements OnChanges, OnDestroy {
  @Input() hmdmLoader: boolean = false;
  @Input() loaderSize: number = 44;
  @Input() loaderColor: string = 'primary';
  @Input() minDisplayDuration: number = 200;
  @Input() showDelay: number = 120;

  private loaderElement: HTMLElement | null = null;
  private spinnerComponentRef: ComponentRef<MatProgressSpinner> | null = null;
  private showTimestamp: number | null = null;
  private showTimeout: ReturnType<typeof setTimeout> | null = null;
  private hideTimeout: ReturnType<typeof setTimeout> | null = null;
  private addedRelativePosition = false;
  private hostIsStatic: boolean | null = null;

  constructor(
    private el: ElementRef,
    private renderer: Renderer2,
    private injector: EnvironmentInjector,
    private appRef: ApplicationRef,
  ) {}

  ngOnChanges(changes: SimpleChanges): void {
    if (changes['hmdmLoader']) {
      if (this.hmdmLoader) {
        if (this.hideTimeout) {
          clearTimeout(this.hideTimeout);
          this.hideTimeout = null;
        }
        if (!this.loaderElement && !this.showTimeout) {
          if (this.showDelay > 0) {
            this.showTimeout = setTimeout(() => {
              this.showTimeout = null;
              if (this.hmdmLoader) {
                this.showLoader();
              }
            }, this.showDelay);
          } else {
            this.showLoader();
          }
        }
      } else {
        if (this.showTimeout) {
          clearTimeout(this.showTimeout);
          this.showTimeout = null;
        }
        this.hideLoaderWithDelay();
      }
    }
  }

  private showLoader(): void {
    if (this.loaderElement) {
      return;
    }

    this.showTimestamp = Date.now();

    const hostElement = this.el.nativeElement;
    if (this.hostIsStatic === null) {
      this.hostIsStatic = window.getComputedStyle(hostElement).position === 'static';
    }

    if (this.hostIsStatic) {
      this.renderer.setStyle(hostElement, 'position', 'relative');
      this.addedRelativePosition = true;
    }

    this.loaderElement = this.renderer.createElement('div');
    this.renderer.addClass(this.loaderElement, 'hmdm-loader-overlay');

    this.spinnerComponentRef = createComponent(MatProgressSpinner, {
      environmentInjector: this.injector,
    });

    this.spinnerComponentRef.instance.diameter = this.loaderSize;
    this.spinnerComponentRef.instance.color = this.loaderColor as any;
    this.spinnerComponentRef.instance.mode = 'indeterminate';

    this.appRef.attachView(this.spinnerComponentRef.hostView);

    const spinnerElement = this.spinnerComponentRef.location.nativeElement;
    this.renderer.appendChild(this.loaderElement, spinnerElement);

    this.renderer.appendChild(hostElement, this.loaderElement);
  }

  private hideLoaderWithDelay(): void {
    if (!this.loaderElement || !this.showTimestamp) {
      return;
    }

    const elapsedTime = Date.now() - this.showTimestamp;
    const remainingTime = Math.max(0, this.minDisplayDuration - elapsedTime);

    this.hideTimeout = setTimeout(() => {
      this.hideLoader();
      this.hideTimeout = null;
    }, remainingTime);
  }

  private hideLoader(): void {
    if (this.loaderElement) {
      this.renderer.removeChild(this.el.nativeElement, this.loaderElement);
      this.loaderElement = null;
    }

    if (this.addedRelativePosition) {
      this.renderer.removeStyle(this.el.nativeElement, 'position');
      this.addedRelativePosition = false;
    }

    if (this.spinnerComponentRef) {
      this.appRef.detachView(this.spinnerComponentRef.hostView);
      this.spinnerComponentRef.destroy();
      this.spinnerComponentRef = null;
    }

    this.showTimestamp = null;
  }

  ngOnDestroy(): void {
    if (this.showTimeout) {
      clearTimeout(this.showTimeout);
      this.showTimeout = null;
    }
    if (this.hideTimeout) {
      clearTimeout(this.hideTimeout);
      this.hideTimeout = null;
    }
    this.hideLoader();
  }
}
