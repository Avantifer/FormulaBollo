import { Directive, ElementRef, inject, Input, OnChanges, OnDestroy } from '@angular/core';
import { ImageService } from '../services/image.service';
import { NgOptimizedImage } from '@angular/common';

@Directive({ selector: 'img[appImageVariants]' })
export class ImageVariantsDirective implements OnChanges, OnDestroy {
  @Input({ required: true }) appImageVariants = '';
  private readonly image = inject<ElementRef<HTMLImageElement>>(ElementRef).nativeElement;
  private readonly images = inject(ImageService);
  private readonly optimized = inject(NgOptimizedImage, { optional: true, self: true });
  // Capture before Angular's existing (error) handlers: those handle failure of the original.
  private readonly retryOriginal = (event: Event) => {
    if (!this.image.hasAttribute('srcset')) return;
    event.stopImmediatePropagation();
    this.image.removeAttribute('srcset');
    this.image.src = this.images.getImageUrl(this.appImageVariants);
  };

  constructor() {
    this.image.addEventListener('error', this.retryOriginal, true);
  }

  ngOnChanges(): void {
    // NgOptimizedImage uses the ImageService loader to set its own srcset.
    if (this.optimized) return;
    const srcset = this.images.getSrcset(this.appImageVariants);
    if (srcset) this.image.setAttribute('srcset', srcset);
    else this.image.removeAttribute('srcset');
  }

  ngOnDestroy(): void {
    this.image.removeEventListener('error', this.retryOriginal, true);
  }
}
