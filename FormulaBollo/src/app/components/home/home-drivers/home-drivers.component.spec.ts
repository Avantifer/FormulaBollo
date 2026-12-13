import { ComponentFixture, TestBed } from '@angular/core/testing';
import { of, Subject, throwError } from 'rxjs';
import { driverPointsFixture, provideComponentTesting } from '../../../../testing/component-test-providers';
import { DriverApiService } from '../../../../shared/services/api/driver-api.service';
import { ResultApiService } from '../../../../shared/services/api/result-api.service';
import { DriverPoints } from '../../../../shared/models/driverPoints';
import { environment } from '../../../../environments/environment';
import { HomeDriversComponent } from './home-drivers.component';

// Empty/error and single-driver fallback regressions are covered in frontend-regressions.spec.ts.
describe('HomeDriversComponent ranking and retry', () => {
  let fixture: ComponentFixture<HomeDriversComponent>;
  let points: jasmine.SpyObj<ResultApiService>;
  let drivers: jasmine.SpyObj<DriverApiService>;
  const ranking = [driverPointsFixture, {
    ...driverPointsFixture, totalPoints: 18,
    driver: { ...driverPointsFixture.driver, id: 2, name: 'Segundo' }
  }, {
    ...driverPointsFixture, totalPoints: 10,
    driver: { ...driverPointsFixture.driver, id: 3, name: 'Tercero' }
  }];

  beforeEach(() => {
    points = jasmine.createSpyObj('ResultApiService', ['getAllDriverPoints']);
    drivers = jasmine.createSpyObj('DriverApiService', ['getAllDrivers']);
    points.getAllDriverPoints.and.returnValue(of(ranking));
    drivers.getAllDrivers.and.returnValue(of([]));
    TestBed.configureTestingModule({
      imports: [HomeDriversComponent],
      providers: [
        ...provideComponentTesting(),
        { provide: ResultApiService, useValue: points },
        { provide: DriverApiService, useValue: drivers }
      ]
    });
    fixture = TestBed.createComponent(HomeDriversComponent);
  });

  afterEach(() => fixture.destroy());

  for (const width of [375, 768, 1280]) {
    for (const count of [0, 1, 2, 10]) {
      for (const withPoints of [true, false]) {
        it(`shows each driver once at ${width}px, count ${count}, points ${withPoints}`, async () => {
          const ranking = Array.from({ length: count }, (_, index) => ({
            ...driverPointsFixture, rank: index + 1,
            driver: { ...driverPointsFixture.driver, id: index + 1, name: 'Piloto ' + (index + 1) }
          }));
          points.getAllDriverPoints.and.returnValue(of(withPoints ? ranking : []));
          drivers.getAllDrivers.and.returnValue(of(ranking.map(point => point.driver)));
          fixture.detectChanges();
          const styles = Array.from(document.styleSheets).flatMap(sheet => {
            try { return Array.from(sheet.cssRules, rule => rule.cssText).filter(rule => !rule.startsWith('@import')); }
            catch { return []; }
          }).join('\n');
          const frame = document.createElement('iframe');
          Object.assign(frame.style, { width: width + 'px', height: '2000px', border: '0' });
          document.body.append(frame);
          try {
            const doc = frame.contentDocument!;
            doc.documentElement.innerHTML = '<head><style>' + styles + '</style></head><body>' + fixture.nativeElement.outerHTML + '</body>';
            await doc.fonts.ready;
            const all = Array.from(doc.querySelectorAll<HTMLAnchorElement>('a[href^="/drivers/"]'));
            const visible = all.filter(link => link.getClientRects().length > 0);
            const order = ranking.map(point => point.driver.name);
            if (width >= 768 && count > 1) [order[0], order[1]] = [order[1], order[0]];
            expect(visible.map(link => link.querySelector('[title]')?.getAttribute('title'))).toEqual(order);
            expect(new Set(visible.map(link => link.href)).size).toBe(count);
            all.filter(link => !visible.includes(link)).forEach(link => {
              let parent: HTMLElement | null = link;
              while (parent && frame.contentWindow!.getComputedStyle(parent).display !== 'none') parent = parent.parentElement;
              expect(parent).withContext('duplicates must be display:none').not.toBeNull();
            });
            const podium = visible.filter(link => link.querySelector('[data-testid="podium-position"]'));
            expect(podium.length).toBe(width >= 768 ? Math.min(count, 3) : 0);
            const rows = visible.filter(link => link.classList.contains('drivers-top10-container'));
            expect(rows.length).toBe(Math.max(0, count - (width >= 768 ? 3 : 1)));
            if (rows.length) expect(rows[0].querySelector('.drivers-top10-start > span')?.textContent?.trim()).toBe(width >= 768 ? '4' : '2');
            if (width >= 768 && count) {
              const steps = podium.map(link => link.querySelector('[data-testid="podium-position"]')!.getBoundingClientRect());
              expect(steps.map(step => step.height)).toEqual(count === 1 ? [96] : count === 2 ? [64, 96] : [64, 96, 48]);
              steps.forEach(step => expect(step.bottom).toBe(steps[0].bottom));
              if (count === 1) {
                const card = podium[0].getBoundingClientRect();
                const container = podium[0].parentElement!.getBoundingClientRect();
                expect(card.left + card.width / 2).toBeCloseTo(container.left + container.width / 2, 0);
              }
              podium.forEach(link => {
                expect(link.querySelector('img')).not.toBeNull();
                expect(link.textContent).toContain('Ferrari');
                expect(link.classList.contains('focus-visible:outline-2')).toBeTrue();
                expect(link.querySelector('a,button,[tabindex]')).toBeNull();
              });
            }
            expect(doc.querySelectorAll('a[href="/drivers"]').length).toBe(count ? 1 : 0);
          } finally { frame.remove(); }
        });
      }
    }
  }

  it('uses identical linked rows for places 2–10 without leader gaps', () => {
    points.getAllDriverPoints.and.returnValue(of(Array.from({ length: 10 }, (_, index) => ({
      ...driverPointsFixture, rank: index + 1, totalPoints: 100 - index * 10,
      positionChange: index === 1 ? 'ADVANCED' : index === 2 ? 'DROPPED' : 'SAME', positionChangeAmount: 1,
      driver: { ...driverPointsFixture.driver, id: index + 1, name: 'Piloto ' + (index + 1) }
    }))));
    fixture.detectChanges();
    const profiles = Array.from(fixture.nativeElement.querySelectorAll('a[href^="/drivers/"]:not(:has([data-testid="podium-position"]))')) as HTMLAnchorElement[];
    expect(profiles[1].className).toBe(profiles[3].className);
    expect(profiles[2].className).toBe(profiles[3].className);
    expect(profiles[0].querySelector('h3.uppercase')).not.toBeNull();
    expect(profiles[0].querySelector('img')).not.toBeNull();
    for (const index of [1, 2]) {
      expect(profiles[index].tagName).toBe('A');
      expect(profiles[index].querySelector('[title]')?.classList.contains('uppercase')).toBeFalse();
      expect(profiles[index].querySelector('.drivers-top10-start > span')?.textContent?.trim()).toBe(String(index + 1));
      expect(profiles[index].querySelector('.drivers-top10-end')?.textContent).toContain((100 - index * 10) + ' Puntos');
      expect(profiles[index].querySelector('.pi-chevron-right')).not.toBeNull();
      expect(profiles[index].querySelector('.drivers-top10-line.border-Ferrari')).not.toBeNull();
      expect(profiles[index].querySelector('.drivers-top10-start > p')?.textContent).toBe('Ferrari');
    }
    expect(profiles[1].querySelector('.sr-only')?.textContent).toBe('Sube 1 puesto');
    expect(profiles[2].querySelector('.sr-only')?.textContent).toBe('Baja 1 puesto');
    expect(fixture.nativeElement.querySelector('.driver-gap')).toBeNull();
    expect(fixture.nativeElement.textContent).not.toMatch(/a (10|20)/);
    const styles = Array.from(document.styleSheets).flatMap(sheet => {
      try { return Array.from(sheet.cssRules, rule => rule.cssText).filter(rule => !rule.startsWith('@import')); }
      catch { return []; }
    }).join('\n');
    for (const width of [375, 610]) {
      const frame = document.createElement('iframe');
      Object.assign(frame.style, { width: width + 'px', height: '1500px', border: '0' });
      document.body.append(frame);
      try {
        const doc = frame.contentDocument!;
        doc.documentElement.innerHTML = '<head><style>' + styles + '</style></head><body>' + fixture.nativeElement.outerHTML + '</body>';
        const rows = Array.from(doc.querySelectorAll<HTMLAnchorElement>('a[href^="/drivers/"]:not(:has([data-testid="podium-position"]))')).slice(1);
        expect(rows[0].offsetHeight).withContext(width + '/height').toBe(rows[2].offsetHeight);
        const gaps = rows.slice(0, 3).map((row, index) => rows[index + 1].getBoundingClientRect().top - row.getBoundingClientRect().bottom);
        expect(gaps[0]).withContext(width + '/2→3').toBe(gaps[2]);
        expect(gaps[1]).withContext(width + '/3→4').toBe(gaps[2]);
      } finally { frame.remove(); }
    }
  });

  it('shows loading until points arrive, then renders the ranking and podium order', async () => {
    const response = new Subject<DriverPoints[]>();
    points.getAllDriverPoints.and.returnValue(response);
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('p-skeleton')).not.toBeNull();
    expect(fixture.nativeElement.querySelectorAll('.drivers-top10-container').length).toBe(9);
    expect(fixture.nativeElement.querySelectorAll('.podium-skeleton').length).toBe(3);
    response.next(ranking);
    await fixture.whenStable();
    expect(points.getAllDriverPoints).toHaveBeenCalledOnceWith(environment.seasonActual.number, 10);
    expect(drivers.getAllDrivers).not.toHaveBeenCalled();
    expect(Array.from(fixture.nativeElement.querySelectorAll('app-top3-drivers > .md\\:hidden a'),
      (link: any) => link.querySelector('[title]')?.getAttribute('title'))).toEqual(ranking.map(point => point.driver.name));
    expect((fixture.componentInstance as any).driverPoints()).toEqual(ranking);
    expect(fixture.nativeElement.querySelector('p-skeleton')).toBeNull();
    expect(fixture.nativeElement.textContent).toContain('Segundo');
    expect(fixture.nativeElement.textContent).toContain('Tercero');
  });

  for (const withPoints of [true, false]) {
    it(`renders ten unique profile links in order and one final standings link, ${withPoints ? 'with' : 'without'} points`, () => {
      const ten = Array.from({ length: 10 }, (_, index) => ({
        ...driverPointsFixture, rank: index === 4 ? 4 : index + 1,
        driver: { ...driverPointsFixture.driver, id: index + 1, name: 'Piloto ' + (index + 1) }
      }));
      points.getAllDriverPoints.and.returnValue(of(withPoints ? ten : []));
      drivers.getAllDrivers.and.returnValue(of(ten.map(point => point.driver)));
      fixture.detectChanges();
      const root: HTMLElement = fixture.nativeElement;
      const profiles = Array.from(root.querySelectorAll<HTMLAnchorElement>('a[href^="/drivers/"]:not(:has([data-testid="podium-position"]))'));
      const names = profiles.map(link => link.querySelector('[title]')?.getAttribute('title'));
      expect(names).toEqual(ten.map(point => point.driver.name));
      expect(new Set(names).size).toBe(10);
      const rows = root.querySelectorAll('.drivers-top10-container');
      expect(rows.length).toBe(9);
      const badges = Array.from(root.querySelectorAll<HTMLElement>('.drivers-top10-start > span:first-child'));
      expect(badges.map(badge => badge.textContent?.trim())).toEqual(withPoints ? ['2', '3', '4', '4', '6', '7', '8', '9', '10'] : ['2', '3', '4', '5', '6', '7', '8', '9', '10']);
      badges.forEach(badge => expect(badge.classList.contains('bg-pit')).toBeTrue());
      const links = root.querySelectorAll<HTMLAnchorElement>('a[href="/drivers"]');
      expect(links.length).toBe(1);
      expect(rows[8].compareDocumentPosition(links[0]) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
      expect(links[0].parentElement?.className).not.toMatch(/md:hidden|hidden|md:block/);
      expect(points.getAllDriverPoints).toHaveBeenCalledOnceWith(environment.seasonActual.number, 10);
      expect(drivers.getAllDrivers.calls.count()).toBe(withPoints ? 0 : 1);
    });
  }

  it('leaves fallback vacancies unnumbered after the podium', () => {
    points.getAllDriverPoints.and.returnValue(of([]));
    drivers.getAllDrivers.and.returnValue(of(['Uno', 'Dos', 'Tres', 'Cuatro', 'Vacante', 'vAcAnTe12', 'Siete'].map((name, id) => ({ ...driverPointsFixture.driver, id, name }))));
    fixture.detectChanges();
    expect(Array.from(fixture.nativeElement.querySelectorAll('.drivers-top10-start > span:first-child'),
      (badge: any) => badge.textContent.trim())).toEqual(['2', '3', '4', '', '', '7']);
  });

  for (const count of [1, 2, 3]) {
    for (const withPoints of [true, false]) {
      it(`shows one final standings link without an empty list for ${count} drivers, ${withPoints ? 'with' : 'without'} points`, () => {
        points.getAllDriverPoints.and.returnValue(of(withPoints ? ranking.slice(0, count) : []));
        drivers.getAllDrivers.and.returnValue(of(withPoints ? [] : ranking.slice(0, count).map(point => point.driver)));
        fixture.detectChanges();
        const root: HTMLElement = fixture.nativeElement;
        const links = root.querySelectorAll<HTMLAnchorElement>('a[href="/drivers"]');
        expect(links.length).toBe(1);
        expect(links[0]?.textContent).toContain('Ver clasificación completa');
        const top3 = root.querySelector('app-top3-drivers')!;
        expect(root.querySelector(':scope > div > app-top10-drivers')).toBeNull();
        expect(root.querySelectorAll('.drivers-top10-container').length).toBe(count - 1);
        expect(root.querySelectorAll('a[href^="/drivers/"]:not(:has([data-testid="podium-position"]))').length).toBe(count);
        expect(top3.nextElementSibling?.contains(links[0])).toBeTrue();
        expect(links[0].parentElement?.className).not.toMatch(/md:hidden|hidden|md:block/);
      });
    }
  }

  it('keeps compact ranking spacing and bottom space at mobile and desktop widths', () => {
    points.getAllDriverPoints.and.returnValue(of(Array.from({ length: 10 }, (_, index) => ({
      ...driverPointsFixture, driver: { ...driverPointsFixture.driver, id: index, name: 'Piloto ' + index }
    }))));
    fixture.detectChanges();
    const styles = Array.from(document.styleSheets).flatMap(sheet => {
      try { return Array.from(sheet.cssRules, rule => rule.cssText).filter(rule => !rule.startsWith('@import')); }
      catch { return []; }
    }).join('\n');
    for (const width of [375, 610, 800, 1280]) {
      const frame = document.createElement('iframe');
      Object.assign(frame.style, { width: width + 'px', height: '1000px', border: '0' });
      document.body.append(frame);
      try {
        const doc = frame.contentDocument!;
        doc.documentElement.innerHTML = '<head><style>' + styles + '</style></head><body>' + fixture.nativeElement.outerHTML + '</body>';
        const podium = Array.from(doc.querySelectorAll('app-top3-drivers > div')).find(el => el.getClientRects().length)!.getBoundingClientRect();
        const row = doc.querySelector('.relative.my-container > app-top10-drivers .drivers-top10-container')!.getBoundingClientRect();
        const link = doc.querySelector<HTMLAnchorElement>('a[href="/drivers"]')!;
        expect(row.top - podium.bottom).withContext('gap at ' + width).toBeLessThanOrEqual(8);
        expect(link.getBoundingClientRect().height).toBeGreaterThan(0);
        const container = doc.querySelector('app-top3-drivers')!.parentElement!;
        expect(container.getBoundingClientRect().bottom - link.parentElement!.getBoundingClientRect().bottom).toBeCloseTo(32, 0);
      } finally { frame.remove(); }
    }
  });

  it('recovers through the rendered retry button after the API fails', async () => {
    points.getAllDriverPoints.and.returnValue(throwError(() => new Error('offline')));
    spyOn(console, 'error');
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[role="alert"]')).not.toBeNull();
    points.getAllDriverPoints.and.returnValue(of(ranking));
    fixture.nativeElement.querySelector('button').click();
    await fixture.whenStable();
    expect(points.getAllDriverPoints).toHaveBeenCalledTimes(2);
    expect(fixture.nativeElement.querySelector('[role="alert"]')).toBeNull();
    expect(fixture.nativeElement.textContent).toContain('Segundo');
  });

  it('cancels the pending request when the component is destroyed', () => {
    const response = new Subject<DriverPoints[]>();
    points.getAllDriverPoints.and.returnValue(response);
    fixture.detectChanges();
    fixture.destroy();
    expect(response.observed).toBeFalse();
    response.next(ranking);
    expect((fixture.componentInstance as any).driverPoints()).toEqual([]);
  });
});
