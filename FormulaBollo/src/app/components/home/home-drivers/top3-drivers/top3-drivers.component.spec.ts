import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideComponentTesting, driverPointsFixture } from '../../../../../testing/component-test-providers';
import { Top3DriversComponent } from './top3-drivers.component';

describe('Top3DriversComponent', () => {
  let component: Top3DriversComponent;
  let fixture: ComponentFixture<Top3DriversComponent>;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [Top3DriversComponent],
      providers: provideComponentTesting(),
    }).compileComponents();

    fixture = TestBed.createComponent(Top3DriversComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  afterEach(() => {
    fixture?.destroy();
  });

  it('should create', () => {
    expect(component).toBeTruthy();
  });

  it('uses the fallback podium order for drivers without points', () => {
    fixture.componentRef.setInput('top3', [0, 1, 2].map(id => ({ ...driverPointsFixture.driver, id })));
    fixture.detectChanges();
    const badges: HTMLElement[] = Array.from(fixture.nativeElement.querySelectorAll('[data-testid="podium-position"]'));
    expect(badges.map(badge => badge.textContent?.trim())).toEqual(['2º', '1º', '3º']);
  });

  it('preserves the fallback position for a single driver after filtering empty slots', () => {
    fixture.componentRef.setInput('top3', [undefined, driverPointsFixture.driver]);
    fixture.detectChanges();
    const badges = fixture.nativeElement.querySelectorAll('[data-testid="podium-position"]');
    expect(badges.length).toBe(1);
    expect(badges[0].textContent.trim()).toBe('1º');
  });

  for (const name of ['Vacante', 'vAcAnTe12']) {
    it('keeps the fallback vacancy card without a position: ' + name, () => {
      fixture.componentRef.setInput('top3', [{ ...driverPointsFixture.driver, name }]);
      fixture.detectChanges();
      const badges = fixture.nativeElement.querySelectorAll('[data-testid="podium-position"]');
      expect(badges.length).toBe(1);
      expect(badges[0].textContent.trim()).toBe('');
    });
  }

  for (const rank of [0, undefined, null]) {
    it('keeps the API card without a falsy position: ' + rank, () => {
      fixture.componentRef.setInput('top3', [{ ...driverPointsFixture, rank }]);
      fixture.detectChanges();
      const badges = fixture.nativeElement.querySelectorAll('[data-testid="podium-position"]');
      expect(badges.length).toBe(1);
      expect(badges[0].textContent.trim()).toBe('');
    });
  }

  it('displays the API championship ranks on the podium including a shared second place', () => {
    // Home sends the visual order: runner-up, leader, third entry.
    fixture.componentRef.setInput('top3', [2, 1, 2].map((rank, index) => Object.assign({
      ...driverPointsFixture, totalPoints: 50,
      driver: { ...driverPointsFixture.driver, id: index + 1, name: 'Driver ' + index }
    }, { rank })));
    fixture.detectChanges();
    const badges: HTMLElement[] = Array.from(fixture.nativeElement.querySelectorAll('[data-testid="podium-position"]'));
    expect(badges.map(badge => badge.textContent?.trim())).toEqual(['2º', '1º', '2º']);
  });

  it('keeps the podium order and readable position contrast in both themes', () => {
    fixture.componentRef.setInput('top3', [2, 1, 3].map(rank => ({ ...driverPointsFixture, rank })));
    fixture.detectChanges();

    const luminance = (color: string): number => {
      const channels = color.match(/[\d.]+/g)!.map(Number);
      expect(channels.length).toBeGreaterThanOrEqual(3);
      expect(channels[3] ?? 1).withContext(`opaque color: ${color}`).toBe(1);
      const [r, g, b] = channels.slice(0, 3).map(channel => {
        const value = channel / 255;
        return value <= 0.04045 ? value / 12.92 : ((value + 0.055) / 1.055) ** 2.4;
      });
      return 0.2126 * r + 0.7152 * g + 0.0722 * b;
    };

    const badges: HTMLElement[] = Array.from(fixture.nativeElement.querySelectorAll('[data-testid="podium-position"]'));
    expect(badges.length).toBe(3);
    const root = document.documentElement;
    const wasDark = root.classList.contains('dark');
    try {
      for (const dark of [false, true]) {
        root.classList.toggle('dark', dark);
        badges.forEach((badge, index) => {
          expect(badge.textContent?.trim()).toBe(['2º', '1º', '3º'][index]);
          const style = getComputedStyle(badge);
          const foreground = luminance(style.color);
          const background = luminance(style.backgroundColor);
          const contrast = (Math.max(foreground, background) + 0.05) / (Math.min(foreground, background) + 0.05);
          expect(contrast).withContext(`badge ${index}, ${dark ? 'dark' : 'light'} theme`).toBeGreaterThanOrEqual(4.5);
        });
      }
    } finally {
      root.classList.toggle('dark', wasDark);
    }
  });
});
