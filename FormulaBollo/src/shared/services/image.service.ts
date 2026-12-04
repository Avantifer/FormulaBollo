import { Injectable } from '@angular/core';
import { ImageLoaderConfig } from '@angular/common';
import { environment } from '../../environments/environment';

@Injectable({
  providedIn: 'root'
})
export class ImageService {
  // With object-cover, the 2400:900 hero needs at least 224 * 2400 / 900 CSS pixels.
  public readonly heroSizes = 'max(100vw, 598px)';
  private readonly heroWidths = [640, 960, 1280, 1920, 2400];
  public readonly heroSrcset = this.heroWidths.map(width => `${width}w`).join(', ');
  public readonly variantLoader = ({ src, width }: ImageLoaderConfig): string =>
    width ? this.getVariantUrl(src, width) : src;

  public getImageUrl(imagePath: string): string {
    const path = imagePath.startsWith(`${environment.apiUrl}/`) ? imagePath.slice(environment.apiUrl.length + 1) : imagePath;
    const encoded = path.split('/').map(segment => {
      try { return encodeURIComponent(decodeURIComponent(segment)); }
      catch { return encodeURIComponent(segment); }
    }).join('/');
    return `${environment.apiUrl}/${encoded}`;
  }

  public getSrcset(imagePath: string): string | null {
    const widths = this.getWidths(imagePath);
    return widths.length ? widths.map(width => `${this.getVariantUrl(imagePath, width)} ${width}w`).join(', ') : null;
  }

  private getWidths(imagePath: string): number[] {
    const path = imagePath.startsWith(`${environment.apiUrl}/`) ? imagePath.slice(environment.apiUrl.length + 1) : imagePath;
    if (/^drivers\/season\d+\/[^/]+\/driver\.webp$/.test(path) ||
        /^teams\/season\d+\/[^/]+\/logo\/logo\.webp$/.test(path)) return [96, 192, 500];
    if (/^races\/[^/]+\/circuit\.avif$/.test(path)) return [640, 960, 1920];
    if (path === 'intro/introImage-v4.avif') return this.heroWidths;
    return [];
  }

  private getVariantUrl(path: string, width: number): string {
    const widths = this.getWidths(path);
    // The last candidate is the original, shared by native srcsets and NgOptimizedImage.
    if (!widths.length || width >= widths[widths.length - 1]) return this.getImageUrl(path);
    return this.getImageUrl(path.replace(/\.[^.]+$/, `-${width}.webp`));
  }
}
