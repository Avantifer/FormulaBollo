import { ComponentFixture, TestBed } from '@angular/core/testing';
import { driverPointsFixture, provideComponentTesting } from '../../../testing/component-test-providers';
import { HomeComponent } from './home.component';
import { ImageService } from '../../../shared/services/image.service';
import { ResultApiService } from '../../../shared/services/api/result-api.service';
import { environment } from '../../../environments/environment';
import { of } from 'rxjs';

describe('HomeComponent', () => {
  let component: HomeComponent;
  let fixture: ComponentFixture<HomeComponent>;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [HomeComponent],
      providers: [...provideComponentTesting(), { provide: ImageService, useClass: ImageService }],
    }).compileComponents();

    spyOn(TestBed.inject(ImageService), 'getImageUrl').and.callThrough();
    spyOn(TestBed.inject(ResultApiService), 'getAllDriverPoints').and.returnValue(of([1, 2, 3].map(rank => ({
      ...driverPointsFixture, rank, totalPoints: 100 - rank * 10,
      driver: { ...driverPointsFixture.driver, id: rank, name: rank === 1 ? 'Piloto con un nombre extraordinariamente largo sin desbordar' : 'Piloto ' + rank }
    }))));
    fixture = TestBed.createComponent(HomeComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  afterEach(() => {
    fixture?.destroy();
  });

  it('should create', () => {
    expect(component).toBeTruthy();
  });

  it('should align the title using the shared container and accent border', () => {
    const title: HTMLHeadingElement = fixture.nativeElement.querySelector('h1');

    expect(title.parentElement?.classList.contains('my-container')).toBeTrue();
    expect(title.classList.contains('border-accent')).toBeTrue();
  });

  it('keeps the compact hero below md and restores the original hero from md in both themes', async () => {
    const styles = Array.from(document.styleSheets).flatMap(sheet => {
      try { return Array.from(sheet.cssRules, rule => rule.cssText).filter(rule => !rule.startsWith('@import')); }
      catch { return []; }
    }).join('\n');
    for (const dark of [false, true]) {
      for (const width of [375, 640, 700, 767, 768, 1024, 1440]) {
        const frame = document.createElement('iframe');
        Object.assign(frame.style, { width: width + 'px', height: '800px', border: '0' });
        document.body.append(frame);
        try {
          const doc = frame.contentDocument!;
          doc.documentElement.innerHTML = '<head><style>' + styles + '</style></head><body>' + fixture.nativeElement.outerHTML + '</body>';
          doc.documentElement.classList.toggle('dark', dark);
          await doc.fonts.ready;
          const view = frame.contentWindow!;
          const hero = doc.querySelector<HTMLElement>('.principal-image')!;
          const title = hero.querySelector('h1')!;
          const titleStyle = view.getComputedStyle(title);
          const mobile = width < 768;
          const large = width >= 1024;
          const fontSize = mobile ? 36 : large ? 99.2 : 72;
          const context = `${width}px/${dark ? 'dark' : 'light'}`;
          expect(hero.getBoundingClientRect().height).withContext(context + '/height').toBe(mobile ? 96 : large ? 360 : 288);
          expect(parseFloat(titleStyle.fontSize)).withContext(context + '/font size').toBeCloseTo(fontSize, 1);
          expect(titleStyle.borderLeftWidth).withContext(context + '/border').toBe(mobile ? '7px' : large ? '12px' : '10px');
          expect(titleStyle.paddingLeft).withContext(context + '/padding').toBe(mobile ? '14px' : large ? '28px' : '20px');
          expect(parseFloat(titleStyle.lineHeight)).withContext(context + '/leading').toBeCloseTo(fontSize * (mobile ? 1 : 0.92), 1);
          expect(view.getComputedStyle(title.parentElement!).paddingBottom).withContext(context + '/title container').toBe(mobile ? '24px' : '0px');
          const season = hero.querySelector<HTMLElement>('.season-label')!;
          expect(season.getClientRects().length > 0).withContext(context + '/season displayed').toBe(mobile);
          expect(view.getComputedStyle(season.parentElement!).display).withContext(context + '/season display').toBe(mobile ? 'block' : 'none');
          const reference = doc.createElement('div');
          reference.style.backgroundImage = mobile
            ? 'linear-gradient(rgb(0 0 0 / 65%), rgb(0 0 0 / 80%))'
            : 'linear-gradient(transparent 55%, var(--pit) 100%)';
          doc.body.append(reference);
          expect(view.getComputedStyle(hero, '::after').backgroundImage).withContext(context + '/gradient').toBe(view.getComputedStyle(reference).backgroundImage);
        } finally { frame.remove(); }
      }
    }
  });

  it('captures the current season at construction and reads it again when remounted', () => {
    const previous = environment.seasonActual;
    try {
      for (const number of [8, 12]) {
        fixture.destroy();
        environment.seasonActual = { ...previous, number };
        fixture = TestBed.createComponent(HomeComponent);
        fixture.detectChanges();
        expect(fixture.nativeElement.querySelector('.season-label')?.textContent.trim()).toBe('Temporada ' + number);
        environment.seasonActual = { ...previous, number: number + 1 };
        fixture.detectChanges();
        expect(fixture.nativeElement.querySelector('.season-label')?.textContent.trim()).toBe('Temporada ' + number);
      }
    } finally { environment.seasonActual = previous; }
  });

  it('fits names and points above the mobile dock and keeps the desktop podium scrollable, without overflow in both themes', async () => {
    const styles = Array.from(document.styleSheets).flatMap(sheet => {
      try { return Array.from(sheet.cssRules, rule => rule.cssText).filter(rule => !rule.startsWith('@import')); }
      catch { return []; }
    }).join('\n');
    for (const dark of [false, true]) {
      for (const [width, height] of [[320, 812], [375, 812], [800, 600], [1280, 720]]) {
        const frame = document.createElement('iframe');
        Object.assign(frame.style, { width: width + 'px', height: height + 'px', border: '0' });
        document.body.append(frame);
        try {
          const doc = frame.contentDocument!;
          doc.documentElement.innerHTML = '<head><style>' + styles + '</style></head><body><header style="height:76px"></header>' +
            fixture.nativeElement.outerHTML + '<nav style="position:fixed;bottom:0;height:70px;width:100%"></nav></body>';
          doc.documentElement.classList.toggle('dark', dark);
          await doc.fonts.ready;
          const view = frame.contentWindow!;
          const context = `${width}x${height}/${dark ? 'dark' : 'light'}`;
          const hero = doc.querySelector<HTMLElement>('.principal-image')!;
          expect(hero.getBoundingClientRect().height).withContext(context + '/hero height').toBe(width < 768 ? 96 : width < 1024 ? 288 : 360);
          const title = hero.querySelector('h1')!;
          const titleBox = title.getBoundingClientRect().toJSON();
          const heroBox = hero.getBoundingClientRect().toJSON();
          const season = hero.querySelector('.season-label');
          expect(season).withContext(context + '/season').not.toBeNull();
          season?.remove();
          expect(title.getBoundingClientRect().toJSON()).withContext(context + '/shell title stays put').toEqual(titleBox);
          expect(hero.getBoundingClientRect().toJSON()).withContext(context + '/shell height stays put').toEqual(heroBox);
          const links = Array.from(doc.querySelectorAll<HTMLAnchorElement>('app-top3-drivers a')).filter(link => link.getClientRects().length);
          expect(links.length).withContext(context).toBe(3);
          const expectedNames = [
            'Piloto con un nombre extraordinariamente largo sin desbordar',
            'Piloto 2',
            'Piloto 3',
          ];
          const expectedPoints = [90, 80, 70];
          if (width >= 768) {
            [expectedNames[0], expectedNames[1]] = [expectedNames[1], expectedNames[0]];
            [expectedPoints[0], expectedPoints[1]] = [expectedPoints[1], expectedPoints[0]];
          }
          for (const [index, link] of links.entries()) {
            expect(link.getBoundingClientRect().height).withContext(context + '/visible card').toBeGreaterThan(0);
            // The restored podium can exceed the initial md+ viewport; its content must remain reachable by scrolling.
            if (width < 768) expect(link.getBoundingClientRect().bottom).withContext(context + '/above dock').toBeLessThanOrEqual(height - 70);
            else {
              view.scrollTo(0, Math.max(0, Math.ceil(link.getBoundingClientRect().bottom - height + 70)));
              expect(link.getBoundingClientRect().bottom).withContext(context + '/above dock after scrolling').toBeLessThanOrEqual(height - 70);
              view.scrollTo(0, 0);
            }
            const name = link.querySelector<HTMLElement>('.driver-name, .drivers-top10-start > span.truncate');
            const points = link.querySelector<HTMLElement>('.driver-points, .drivers-top10-end > span.whitespace-nowrap');
            expect(name).withContext(context + '/driver name').not.toBeNull();
            expect(points).withContext(context + '/driver points').not.toBeNull();
            if (!name || !points) continue;
            expect(name.textContent?.trim()).withContext(context + '/expected driver name').toBe(expectedNames[index]);
            expect(points.textContent?.trim().toLowerCase()).withContext(context + '/expected driver points').toBe(expectedPoints[index] + ' puntos');
            for (const text of [name, points]) {
              const box = text.getBoundingClientRect();
              expect(box.width).withContext(context + '/visible text').toBeGreaterThan(0);
              if (width < 768) expect(box.bottom).withContext(context + '/visible points and name').toBeLessThanOrEqual(height - 70);
              else {
                expect(box.left).withContext(context + '/text inside card').toBeGreaterThanOrEqual(link.getBoundingClientRect().left);
                expect(box.right).withContext(context + '/text inside card').toBeLessThanOrEqual(link.getBoundingClientRect().right);
                expect(box.bottom).withContext(context + '/text inside card').toBeLessThanOrEqual(link.getBoundingClientRect().bottom);
              }
              expect(view.getComputedStyle(text).visibility).toBe('visible');
            }
          }
          for (const element of Array.from(doc.querySelectorAll<HTMLElement>('.principal-image *, app-top3-drivers *'))) {
            if (element.textContent?.trim() && element.children.length === 0) {
              expect(parseFloat(view.getComputedStyle(element).fontSize)).withContext(context + '/minimum text').toBeGreaterThanOrEqual(12);
            }
          }
          expect(doc.documentElement.scrollWidth).withContext(context + '/horizontal overflow').toBeLessThanOrEqual(width);
        } finally { frame.remove(); }
      }
    }
  });

  it('keeps the normal hero image eager and high priority for LCP', () => {
    const image = fixture.nativeElement.querySelector('.principal-image img') as HTMLImageElement;
    expect(TestBed.inject(ImageService).getImageUrl).toHaveBeenCalledWith('intro/introImage-v4.avif');
    expect(image.getAttribute('src')).toBe(TestBed.inject(ImageService).getImageUrl('intro/introImage-v4.avif'));
    expect(image.loading).toBe('eager');
    expect(image.getAttribute('fetchpriority')).toBe('high');
    expect(image.getAttribute('alt')).toBe('');
    expect(image.getAttribute('srcset')).toBe(TestBed.inject(ImageService).getSrcset('intro/introImage-v4.avif'));
    expect(image.getAttribute('srcset')).toBe([...[640, 960, 1280, 1920]
      .map(width => `${TestBed.inject(ImageService).getImageUrl(`intro/introImage-v4-${width}.webp`)} ${width}w`),
      `${TestBed.inject(ImageService).getImageUrl('intro/introImage-v4.avif')} 2400w`].join(', '));
    expect(image.getAttribute('sizes')).toBe('max(100vw, 598px)');
  });

  it('removes a failed hero image while preserving height, pit background and title in both themes', () => {
    const hero = fixture.nativeElement.querySelector('.principal-image') as HTMLElement;
    const height = hero.getBoundingClientRect().height;
    expect(height).toBeGreaterThan(0);
    hero.querySelector('img')!.dispatchEvent(new Event('error'));
    fixture.detectChanges();
    expect(hero.querySelector('img')).not.toBeNull();
    expect(hero.querySelector('img')!.hasAttribute('srcset')).toBeFalse();
    hero.querySelector('img')!.dispatchEvent(new Event('error'));
    fixture.detectChanges();
    const root = document.documentElement;
    const wasDark = root.classList.contains('dark');
    try {
      for (const dark of [false, true]) {
        root.classList.toggle('dark', dark);
        expect(hero.querySelector('img')).toBeNull();
        expect(hero.getBoundingClientRect().height).toBe(height);
        expect(getComputedStyle(hero).backgroundColor).toBe(dark ? 'rgb(8, 9, 11)' : 'rgb(20, 23, 27)');
        const title = hero.querySelector('h1')!;
        expect(title.textContent!.trim()).toBe('Formula Bollo');
        expect(getComputedStyle(title).color).toBe('rgb(255, 255, 255)');
      }
    } finally { root.classList.toggle('dark', wasDark); }
  });
});
