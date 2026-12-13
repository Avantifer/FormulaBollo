import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideComponentTesting, driverPointsFixture } from '../../../../../testing/component-test-providers';
import { Top3DriversComponent } from './top3-drivers.component';
import { By } from '@angular/platform-browser';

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

  for (const count of [1, 2, 3]) {
    for (const withPoints of [false, true]) {
      it(`renders ${count} drivers in natural order, ${withPoints ? 'with' : 'without'} points and without empty slots`, () => {
        const ranking = [1, 2, 3].slice(0, count).map(rank => ({
          ...driverPointsFixture, rank, totalPoints: 30 - rank * 5,
          driver: { ...driverPointsFixture.driver, id: rank, name: 'Piloto ' + rank }
        }));
        fixture.componentRef.setInput('top3', withPoints ? ranking : ranking.map(point => point.driver));
        fixture.detectChanges();
        const links: HTMLAnchorElement[] = Array.from(fixture.nativeElement.querySelectorAll('a'));
        expect(links.length).toBe(count);
        expect(links.map(link => link.querySelector('[title]')?.getAttribute('title'))).toEqual(ranking.map(point => point.driver.name));
        expect(links.map(link => link.querySelector('.driver-rank, .drivers-top10-start > span:first-child')?.textContent?.trim())).toEqual(ranking.map((point, index) => point.rank + (index === 0 ? 'º' : '')));
        expect(links.map(link => link.querySelector('.driver-points, .drivers-top10-end > span:first-child')?.textContent?.trim())).toEqual(ranking.map((point, index) => (withPoints ? point.totalPoints : 0) + (index === 0 ? ' puntos' : ' Puntos')));
        expect(links[0]?.textContent).toContain('Ferrari · #7');
        expect(fixture.nativeElement.querySelectorAll('.driver-gap').length).toBe(0);
      });
    }
  }

  it('omits leader gap text for different, tied and zero scores', () => {
    for (const scores of [[30, 30, 12], [0, 0, 0]]) {
      fixture.componentRef.setInput('top3', scores.map((totalPoints, index) => ({
        ...driverPointsFixture, rank: index === 0 ? 1 : 2, totalPoints
      })));
      fixture.detectChanges();
      expect(Array.from(fixture.nativeElement.querySelectorAll('.driver-gap'), (el: any) => el.textContent.trim()))
        .toEqual([]);
    }
  });

  it('uses the desktop width for one driver and stacks shared rows to the right of the leader', () => {
    const styles = Array.from(document.styleSheets).flatMap(sheet => {
      try { return Array.from(sheet.cssRules, rule => rule.cssText).filter(rule => !rule.startsWith('@import')); }
      catch { return []; }
    }).join('\n');
    for (const count of [1, 2, 3]) {
      fixture.componentRef.setInput('top3', [1, 2, 3].slice(0, count).map(rank => ({ ...driverPointsFixture, rank })));
      fixture.detectChanges();
      const frame = document.createElement('iframe');
      Object.assign(frame.style, { width: '800px', height: '600px', border: '0' });
      document.body.append(frame);
      try {
        const doc = frame.contentDocument!;
        doc.documentElement.innerHTML = '<head><style>' + styles + '</style></head><body>' + fixture.nativeElement.outerHTML + '</body>';
        const cards = Array.from(doc.querySelectorAll('a'), link => link.getBoundingClientRect());
        expect(cards.length).toBe(count);
        if (count === 1) {
          expect(cards[0].width).toBe(doc.body.clientWidth);
        } else {
          expect(cards[0].top).toBe(cards[1].top);
          expect(cards[1].height).toBeLessThan(cards[0].height);
          expect(cards[1].left).toBeGreaterThan(cards[0].right);
          if (count === 3) {
            expect(cards[2].left).toBe(cards[1].left);
            expect(cards[2].top - cards[1].bottom).toBe(4);
            expect(cards[0].bottom).toBeGreaterThanOrEqual(cards[2].bottom);
          }
        }
      } finally { frame.remove(); }
    }
  });

  it('makes every card one keyboard accessible profile link with visible focus and no nested controls', () => {
    fixture.componentRef.setInput('top3', [1, 2, 3].map(id => ({ ...driverPointsFixture,
      driver: { ...driverPointsFixture.driver, id, name: 'Piloto ' + id }
    })));
    fixture.detectChanges();
    const links = fixture.debugElement.queryAll(By.css('a'));
    expect(links.length).toBe(3);
    links.forEach((link, index) => {
      const element: HTMLAnchorElement = link.nativeElement;
      expect(element.getAttribute('href')).toBe('/drivers/Piloto_' + (index + 1));
      expect(element.tabIndex).toBe(0);
      expect(element.classList.contains('focus-visible:outline-2')).toBeTrue();
      expect(element.querySelector('a,button,input,[tabindex]')).toBeNull();
      expect(link.listeners.filter(listener => listener.name === 'click').length).toBe(1);
      element.querySelectorAll('img').forEach(image => expect(image.alt).toBe('Piloto ' + (index + 1)));
    });
    expect(links[0]?.nativeElement.querySelector('img')).not.toBeNull();
  });

  it('uses the existing team color classes for the stripe, ring and compact row borders', () => {
    fixture.componentRef.setInput('top3', [1, 2, 3].map(rank => ({ ...driverPointsFixture, rank,
      driver: { ...driverPointsFixture.driver, team: { ...driverPointsFixture.driver.team, name: 'Red Bull' } }
    })));
    fixture.detectChanges();
    const links = fixture.nativeElement.querySelectorAll('a');
    expect(links.length).toBe(3);
    expect(links[0]?.querySelector('.bg-Red_Bull')).not.toBeNull();
    expect(links[0]?.querySelector('.border-4.border-Red_Bull img')).not.toBeNull();
    for (const index of [1, 2]) expect(links[index]?.querySelector('.absolute.border-l-4.border-Red_Bull')).not.toBeNull();
  });

  it('preserves the fallback position for a single driver after filtering empty slots', () => {
    fixture.componentRef.setInput('top3', [undefined, driverPointsFixture.driver]);
    fixture.detectChanges();
    const badges = fixture.nativeElement.querySelectorAll('.driver-rank, .drivers-top10-start > span:first-child');
    expect(badges.length).toBe(1);
    expect(badges[0].textContent.trim()).toBe('1º');
  });

  for (const name of ['Vacante', 'vAcAnTe12']) {
    it('keeps the fallback vacancy card without a position: ' + name, () => {
      fixture.componentRef.setInput('top3', [{ ...driverPointsFixture.driver, name }]);
      fixture.detectChanges();
      const badges = fixture.nativeElement.querySelectorAll('.driver-rank, .drivers-top10-start > span:first-child');
      expect(badges.length).toBe(1);
      expect(badges[0].textContent.trim()).toBe('');
    });

    it('leaves fallback vacancies unnumbered in the shared second and third rows: ' + name, () => {
      fixture.componentRef.setInput('top3', [driverPointsFixture.driver,
        { ...driverPointsFixture.driver, id: 2, name },
        { ...driverPointsFixture.driver, id: 3, name }]);
      fixture.detectChanges();
      const positions = Array.from(fixture.nativeElement.querySelectorAll('.drivers-top10-start > span:first-child'),
        (badge: any) => badge.textContent.trim());
      expect(positions).toEqual(['', '']);
      expect(fixture.nativeElement.querySelectorAll('a').length).toBe(3);
    });
  }

  for (const rank of [0, undefined, null]) {
    it('keeps the API card without a falsy position: ' + rank, () => {
      fixture.componentRef.setInput('top3', [{ ...driverPointsFixture, rank }]);
      fixture.detectChanges();
      const badges = fixture.nativeElement.querySelectorAll('.driver-rank, .drivers-top10-start > span:first-child');
      expect(badges.length).toBe(1);
      expect(badges[0].textContent.trim()).toBe('');
    });
  }

  it('displays the API championship ranks on the podium including a shared second place', () => {
    fixture.componentRef.setInput('top3', [1, 2, 2].map((rank, index) => Object.assign({
      ...driverPointsFixture, totalPoints: 50,
      driver: { ...driverPointsFixture.driver, id: index + 1, name: 'Driver ' + index }
    }, { rank })));
    fixture.detectChanges();
    const badges: HTMLElement[] = Array.from(fixture.nativeElement.querySelectorAll('.driver-rank, .drivers-top10-start > span:first-child'));
    expect(badges.map(badge => badge.textContent?.trim())).toEqual(['1º', '2', '2']);
  });

  it('keeps the podium order and readable position contrast in both themes', () => {
    fixture.componentRef.setInput('top3', [1, 2, 3].map(rank => ({ ...driverPointsFixture, rank })));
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

    const badges: HTMLElement[] = Array.from(fixture.nativeElement.querySelectorAll('.driver-rank, .drivers-top10-start > span:first-child'));
    expect(badges.length).toBe(3);
    const root = document.documentElement;
    const wasDark = root.classList.contains('dark');
    try {
      for (const dark of [false, true]) {
        root.classList.toggle('dark', dark);
        badges.forEach((badge, index) => {
          expect(badge.textContent?.trim()).toBe(['1º', '2', '3'][index]);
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
