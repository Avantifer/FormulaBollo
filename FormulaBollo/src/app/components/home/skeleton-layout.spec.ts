import { ComponentFixture, TestBed } from '@angular/core/testing';
import { of, Subject } from 'rxjs';
import { driverPointsFixture, provideComponentTesting, teamPointsFixture } from '../../../testing/component-test-providers';
import { ConfigurationApiService } from '../../../shared/services/api/configuration-api.service';
import { ResultApiService } from '../../../shared/services/api/result-api.service';
import { SeasonApiService } from '../../../shared/services/api/season-api.service';
import { TeamApiService } from '../../../shared/services/api/team-api.service';
import { HomeDriversComponent } from './home-drivers/home-drivers.component';
import { HomeTeamsComponent } from './home-teams/home-teams.component';
import { HomeConfigurationComponent } from './home-configuration/home-configuration.component';
import { DriversRankingComponent } from '../drivers/drivers-ranking/drivers-ranking.component';
import { TeamsRankingComponent } from '../teams/teams-ranking/teams-ranking.component';
import { DriversComponent } from '../drivers/drivers.component';
import { TeamsComponent } from '../teams/teams.component';

describe('Skeleton layout parity', () => {
  const drivers = Array.from({ length: 20 }, (_, index) => ({
    ...driverPointsFixture, rank: index + 1,
    driver: { ...driverPointsFixture.driver, id: index + 1, name: 'Piloto ' + (index + 1) }
  }));
  const teams = Array.from({ length: 10 }, (_, index) => ({
    ...teamPointsFixture, rank: index + 1, totalPoints: 43 - index,
    team: { ...teamPointsFixture.team, id: index + 1, name: 'Equipo ' + (index + 1) }
  }));
  let fixture: ComponentFixture<unknown>;

  beforeEach(() => TestBed.configureTestingModule({ providers: provideComponentTesting() }));
  afterEach(() => fixture?.destroy());

  async function compare(loading: string, loaded: string, selectors: (string | [string, string])[], count: number): Promise<void> {
    const styles = Array.from(document.styleSheets).flatMap(sheet => {
      try { return Array.from(sheet.cssRules, rule => rule.cssText).filter(rule => !rule.startsWith('@import')); }
      catch { return []; }
    }).join('\n');
    for (const width of [375, 610, 768, 1280]) {
      const frame = document.createElement('iframe');
      Object.assign(frame.style, { width: width + 'px', height: '20000px', border: '0' });
      document.body.append(frame);
      try {
        const doc = frame.contentDocument!;
        doc.documentElement.innerHTML = '<head><style>' + styles + '</style></head><body></body>';
        // Both states occupy the same container width and use the real, compiled component styles.
        doc.body.innerHTML = '<div id="loading">' + loading + '</div><div id="loaded">' + loaded + '</div>';
        void doc.body.offsetHeight;
        await doc.fonts.ready;
        for (const dark of [false, true]) {
          doc.documentElement.classList.toggle('dark', dark);
          for (const selector of selectors) {
            const [loadingSelector, loadedSelector] = typeof selector === 'string' ? [selector, selector] : selector;
            const before = Array.from(doc.querySelectorAll<HTMLElement>('#loading ' + loadingSelector)).filter(el => el.getClientRects().length);
            const after = Array.from(doc.querySelectorAll<HTMLElement>('#loaded ' + loadedSelector)).filter(el => el.getClientRects().length);
            const context = `${width}/${dark ? 'dark' : 'light'}/${selector}`;
            expect(before.length).withContext(context + ' count').toBe(after.length);
            if (selector === selectors[0]) expect(before.length).withContext(context + ' typical count').toBe(loadingSelector === '.drivers-top10-container' && width >= 768 ? 7 : count);
            if (loadingSelector === '.podium-skeleton') expect(before.length).withContext(context + ' podium count').toBe(width >= 768 ? 3 : 0);
            const originBefore = doc.querySelector('#loading')!.getBoundingClientRect();
            const originAfter = doc.querySelector('#loaded')!.getBoundingClientRect();
            before.forEach((element, index) => {
              if (!after[index]) return;
              const a = element.getBoundingClientRect();
              const b = after[index].getBoundingClientRect();
              expect(a.height).withContext(context + '/' + index + ' nonzero').toBeGreaterThan(0);
              expect(Math.abs(a.height - b.height)).withContext(context + '/' + index + ' height').toBeLessThanOrEqual(2);
              if (loadingSelector === '.relative.my-container') {
                expect(element.offsetHeight).withContext(context + ' total height').toBe(after[index].offsetHeight);
              }
              expect(Math.abs(a.width - b.width)).withContext(context + '/' + index + ' width').toBeLessThanOrEqual(2);
              expect(Math.abs(a.top - originBefore.top - b.top + originAfter.top)).withContext(context + '/' + index + ' top').toBeLessThanOrEqual(2);
              expect(Math.abs(a.left - originBefore.left - b.left + originAfter.left)).withContext(context + '/' + index + ' left').toBeLessThanOrEqual(2);
              if (element.classList.contains('ranking-row')) {
                const view = frame.contentWindow!;
                expect(view.getComputedStyle(element).gridTemplateColumns).withContext(context + ' columns')
                  .toBe(view.getComputedStyle(after[index]).gridTemplateColumns);
              }
            });
          }
          expect(doc.querySelector<HTMLElement>('#loading')!.scrollWidth).withContext(width + '/overflow').toBeLessThanOrEqual(width);
        }
      } finally { frame.remove(); }
    }
  }

  it('matches the mobile leader or desktop podium, rows, final link and exact total height', async () => {
    const response = new Subject<typeof drivers>();
    spyOn(TestBed.inject(ResultApiService), 'getAllDriverPoints').and.returnValue(response);
    fixture = TestBed.createComponent(HomeDriversComponent);
    fixture.detectChanges();
    const loading = fixture.nativeElement.outerHTML;
    response.next(drivers.slice(0, 10));
    fixture.detectChanges();
    await compare(loading, fixture.nativeElement.outerHTML,
      ['.drivers-top10-container', ['.leader-skeleton', 'app-top3-drivers > .md\\:hidden > a'], ['.podium-skeleton', 'a:has([data-testid="podium-position"])'], '.relative.my-container > .mt-3', '.relative.my-container'], 9);
  });

  it('keeps the existing ten home team card heights and grid', async () => {
    const request = new Subject<typeof teams[0]['team'][]>();
    spyOn(TestBed.inject(TeamApiService), 'getAllTeams').and.returnValue(request);
    fixture = TestBed.createComponent(HomeTeamsComponent);
    fixture.detectChanges();
    const loading = fixture.nativeElement.outerHTML;
    request.next(teams.map(row => row.team));
    fixture.detectChanges();
    await compare(loading, fixture.nativeElement.outerHTML, ['.grid > *'], 10);
  });

  it('matches configuration sections, 6/6/5 items and the information box', async () => {
    const labels = [
      'Carrera', 'Clasificación', 'Rendimiento del vehículo', 'Configuración del coche',
      'Categoría del vehículo', 'Reglas y banderas', 'Fantasma', 'Daños monoplaza',
      'Frecuencia de los daños', 'Vuelta de formación', 'Tipo de superficie', 'Colisiones',
      'Coche de seguridad', 'Combustible bajo', 'Normativa del parc fermé',
      'Severidad al saltarse curvas', 'Temperatura neumáticos'
    ];
    const configurations = Array.from({ length: 17 }, (_, index) => ({ id: index, setting: 'Ajuste', settingValue: 'Estándar' }));
    const response = new Subject<typeof configurations>();
    spyOn(TestBed.inject(ConfigurationApiService), 'getAllConfigurations').and.returnValue(response);
    fixture = TestBed.createComponent(HomeConfigurationComponent);
    fixture.detectChanges();
    expect(Array.from(fixture.nativeElement.querySelectorAll('.grid.grid-cols-2 > div > p:first-child'), (p: Element) => p.textContent.trim()))
      .toEqual(labels.map(label => label + ':'));
    const loading = fixture.nativeElement.outerHTML;
    response.next(labels.map((setting, id) => ({ id, setting, settingValue: 'Estándar' })));
    fixture.detectChanges();
    expect(Array.from(fixture.nativeElement.querySelectorAll('.grid.grid-cols-2 > div > p:first-child'), (p: Element) => p.textContent.trim()))
      .toEqual(labels.map(label => label + ':'));
    await compare(loading, fixture.nativeElement.outerHTML,
      ['.grid.grid-cols-2 > div', '.grid.xl\\:grid-cols-3 > div', '.bg-panel > .mt-6', '.bg-panel'], 17);
  });

  for (const kind of ['drivers', 'teams'] as const) {
    it(`matches ${kind} ranking rows, columns, borders and gaps`, async () => {
      const response = new Subject<any>();
      if (kind === 'drivers') {
        spyOn(TestBed.inject(ResultApiService), 'getAllDriverPoints').and.returnValue(response);
        fixture = TestBed.createComponent(DriversRankingComponent);
      } else {
        spyOn(TestBed.inject(TeamApiService), 'getllTeamsWithDrivers').and.returnValue(response);
        fixture = TestBed.createComponent(TeamsRankingComponent);
      }
      fixture.detectChanges();
      const loading = fixture.nativeElement.outerHTML;
      response.next(kind === 'drivers' ? drivers : teams);
      await new Promise(resolve => setTimeout(resolve, 120));
      fixture.detectChanges();
      const wrap = (html: string) => '<div class="my-container"><section class="p-3 md:p-6">' + html + '</section></div>';
      const pieces = kind === 'drivers'
        ? ['.ranking-row', '.driver-identity', '.points-score', '.points-track', '.driver-number']
        : ['.ranking-row', '.team-name', '.team-car', '.team-badge', '.profile-indicator', '.ranking'];
      await compare(wrap(loading), wrap(fixture.nativeElement.outerHTML), pieces, kind === 'drivers' ? 20 : 10);
    });

    it(`reserves ${kind} filters and ranking before seasons arrive without fetching standings`, async () => {
      const seasons = new Subject<any[]>();
      spyOn(TestBed.inject(SeasonApiService), 'getSeasons').and.returnValue(seasons);
      const results = kind === 'drivers'
        ? spyOn(TestBed.inject(ResultApiService), 'getAllDriverPoints').and.returnValue(new Subject())
        : spyOn(TestBed.inject(TeamApiService), 'getllTeamsWithDrivers').and.returnValue(new Subject());
      spyOn(TestBed.inject(TeamApiService), 'getAllTeams').and.returnValue(of(teams.map(row => row.team)));
      fixture = kind === 'drivers' ? TestBed.createComponent(DriversComponent) : TestBed.createComponent(TeamsComponent);
      fixture.detectChanges();
      const root: HTMLElement = fixture.nativeElement;
      expect(root.querySelectorAll('.ranking-row').length).toBe(kind === 'drivers' ? 20 : 10);
      expect(root.querySelector('.team-logos')).not.toBeNull();
      expect(results).not.toHaveBeenCalled();
      const loading = root.outerHTML;
      seasons.next([driverPointsFixture.driver.season]);
      fixture.detectChanges();
      expect(root.querySelectorAll('.ranking-row').length).toBe(kind === 'drivers' ? 20 : 10);
      expect(results).toHaveBeenCalledTimes(1);
      await compare(loading, root.outerHTML, ['.team-logos', '.ranking'], 1);
    });
  }
});
