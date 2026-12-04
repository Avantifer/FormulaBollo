import { ImageService } from './image.service';
import { environment } from '../../environments/environment';

describe('ImageService variants', () => {
  const service = new ImageService();
  it('encodes spaces and unicode and centralizes variant URLs', () => {
    expect(service.getSrcset('drivers/season3/Peña López/driver.webp')).toBe(
      `${environment.apiUrl}/drivers/season3/Pe%C3%B1a%20L%C3%B3pez/driver-96.webp 96w, ${environment.apiUrl}/drivers/season3/Pe%C3%B1a%20L%C3%B3pez/driver-192.webp 192w, ${environment.apiUrl}/drivers/season3/Pe%C3%B1a%20L%C3%B3pez/driver.webp 500w`);
    expect(service.getSrcset('teams/season3/A/logo/logo.webp')).toContain('logo-192.webp 192w');
    expect(service.getSrcset('races/A/circuit.avif')).toContain('circuit-960.webp 960w');
    expect(service.getSrcset('intro/introImage-v4.avif')).not.toContain('introImage-v4-2400.webp');
  });
  it('ends every supported srcset with the full resolution original', () => {
    for (const [path, width] of [
      ['drivers/season3/A/driver.webp', 500],
      ['teams/season3/A/logo/logo.webp', 500],
      ['races/A/circuit.avif', 1920],
      ['intro/introImage-v4.avif', 2400],
    ] as const) {
      const candidates = service.getSrcset(path)!.split(', ');
      expect(candidates.pop()).withContext(path).toBe(`${service.getImageUrl(path)} ${width}w`);
    }
  });
  it('uses the original hero at 2400w through the optimized image loader too', () => {
    const src = service.getImageUrl('intro/introImage-v4.avif');
    expect(service.variantLoader({ src, width: 2400 })).toBe(src);
    expect(service.variantLoader({ src })).toBe(src);
    expect(service.heroSrcset.split(', ').map(candidate => {
      const width = Number(candidate.slice(0, -1));
      return `${service.variantLoader({ src, width })} ${candidate}`;
    }).join(', ')).toBe(service.getSrcset(src)!);
  });
  it('accepts its own absolute URLs without double encoding', () => {
    expect(service.getSrcset(service.getImageUrl('drivers/season3/A B/driver.webp')))
      .toBe(service.getSrcset('drivers/season3/A B/driver.webp'));
  });
  it('keeps URL delimiters in filenames out of the srcset syntax', () => {
    expect(service.getSrcset('drivers/season3/A, B#é%/driver.webp'))
      .toContain('/A%2C%20B%23%C3%A9%25/driver-96.webp 96w');
  });
  it('excludes placeholders, other formats, cars, flags and existing variants', () => {
    for (const path of ['drivers/default/default.webp', 'drivers/season3/A/driver.png',
      'drivers/season3/A/driver-96.webp', 'teams/season3/A/car/car.webp', 'races/A/flag.avif', '']) {
      expect(service.getSrcset(path)).withContext(path).toBeNull();
    }
  });
});
