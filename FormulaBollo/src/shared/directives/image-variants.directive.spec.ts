import { Component, inject, ChangeDetectionStrategy } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { ImageVariantsDirective } from './image-variants.directive';
import { ImageService } from '../services/image.service';

@Component({
  imports: [ImageVariantsDirective],
  changeDetection: ChangeDetectionStrategy.Eager,
  template: `<img [src]="images.getImageUrl(path)" [appImageVariants]="path" sizes="32px" (error)="errors = errors + 1" />`,
})
class ImageHost {
  readonly images = inject(ImageService);
  path = 'drivers/season3/A B/driver.webp';
  errors = 0;
}

describe('ImageVariantsDirective', () => {
  it('shows the original after a real missing variant response', async () => {
    const images = TestBed.inject(ImageService);
    const canvas = document.createElement('canvas');
    canvas.width = canvas.height = 192;
    const original = canvas.toDataURL();
    spyOn(images, 'getImageUrl').and.returnValue(original);
    spyOn(images, 'getSrcset').and.returnValue('/missing-image-variant-for-test.webp 96w');
    const fixture = TestBed.createComponent(ImageHost);
    fixture.detectChanges();
    const image: HTMLImageElement = fixture.nativeElement.querySelector('img');
    try {
      await new Promise<void>((resolve, reject) => {
        const timer = setTimeout(() => reject(new Error('Original did not load after missing variant')), 3000);
        image.addEventListener('load', () => { clearTimeout(timer); resolve(); }, { once: true });
      });
      await image.decode();
      const bitmap = await createImageBitmap(image);
      expect(bitmap.width).toBe(192);
      expect(bitmap.height).toBe(192);
      bitmap.close();
      expect(image.naturalWidth).toBeGreaterThan(0);
      expect(image.currentSrc).toBe(original);
      expect(image.hasAttribute('srcset')).toBeFalse();
      expect(fixture.componentInstance.errors).toBe(0);
    } finally { fixture.destroy(); }
  });

  it('retries the original before forwarding errors, and resets when reused for another image', () => {
    const fixture = TestBed.createComponent(ImageHost);
    fixture.detectChanges();
    const image: HTMLImageElement = fixture.nativeElement.querySelector('img');
    const host = fixture.componentInstance;
    expect(image.getAttribute('srcset')).toBe(host.images.getSrcset(host.path));
    image.dispatchEvent(new Event('error'));
    fixture.detectChanges();
    expect(image.hasAttribute('srcset')).toBeFalse();
    expect(image.src).toBe(host.images.getImageUrl(host.path));
    expect(host.errors).toBe(0);
    image.dispatchEvent(new Event('error'));
    expect(host.errors).toBe(1);
    host.path = 'teams/season3/A/logo/logo.webp';
    fixture.detectChanges();
    expect(image.getAttribute('srcset')).toBe(host.images.getSrcset(host.path));
    fixture.destroy();
    image.dispatchEvent(new Event('error'));
    expect(image.hasAttribute('srcset')).toBeTrue();
  });

  it('leaves unsupported images and their error handlers alone', () => {
    const fixture = TestBed.createComponent(ImageHost);
    fixture.componentInstance.path = 'drivers/default/default.webp';
    fixture.detectChanges();
    const image: HTMLImageElement = fixture.nativeElement.querySelector('img');
    expect(image.hasAttribute('srcset')).toBeFalse();
    image.dispatchEvent(new Event('error'));
    expect(fixture.componentInstance.errors).toBe(1);
    fixture.destroy();
  });
});
