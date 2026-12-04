import { Location } from '@angular/common';
import { Component, provideZonelessChangeDetection, ChangeDetectionStrategy } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideHttpClient, withXhr } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { provideRouter, TitleStrategy } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { MessageService } from 'primeng/api';
import { of, Subject } from 'rxjs';
import { routes } from '../../app/app.routes';
import { SeasonApiService } from './api/season-api.service';
import { RaceApiService } from './api/race-api.service';
import { ResultApiService } from './api/result-api.service';
import { PenaltiesApiService } from './api/penalties-api.service';
import { PageTitleStrategy } from './page-title.strategy';
import { Season } from '../models/season';
import { Race } from '../models/race';
import { TeamApiService } from './api/team-api.service';
import { DriverApiService } from './api/driver-api.service';
import { teamPointsFixture } from '../../testing/component-test-providers';

@Component({ changeDetection: ChangeDetectionStrategy.Eager,
 template: '<h1>Listado</h1>' })
class ListComponent {}

describe('SEO navigation with real detail routes', () => {
  const season = new Season(3, 'Temporada 3', 3);
  let harness: RouterTestingHarness;
  let raceResponse: Subject<Race[]>;

  beforeEach(async () => {
    raceResponse = new Subject<Race[]>();
    TestBed.configureTestingModule({ providers: [
      provideZonelessChangeDetection(), provideHttpClient(withXhr()), provideHttpClientTesting(), MessageService,
      provideRouter([
        { path: 'home', title: 'Inicio', component: ListComponent },
        { path: 'results', title: 'Resultados', component: ListComponent },
        ...routes.filter(route => ['drivers/:name', 'teams/:name', 'results/:name/:season', '**'].includes(route.path!))
      ]),
      { provide: TitleStrategy, useExisting: PageTitleStrategy },
      { provide: SeasonApiService, useValue: {
        getSeasons: () => of([season]), getSeasonByDriverName: () => of([]), getSeasonByTeamName: () => of([])
      } },
      { provide: RaceApiService, useValue: { getAllRaces: () => raceResponse } },
      { provide: ResultApiService, useValue: { getAllResultsPerRacePilots: () => of([]) } },
      { provide: PenaltiesApiService, useValue: { getPenaltiesByRace: () => of([]) } }
    ] });
    harness = await RouterTestingHarness.create();
  });

  for (const section of ['drivers', 'teams']) {
    it(`shows not-found for an absent ${section} profile, preserves the address and clears noindex on leaving`, async () => {
      await harness.navigateByUrl(`/${section}/Nadie_Xyz`);
      await harness.fixture.whenStable();
      harness.detectChanges();
      expect(harness.routeNativeElement?.querySelector('h1')?.textContent).toContain('Página no encontrada');
      expect(TestBed.inject(Location).path()).toBe(`/${section}/Nadie_Xyz`);
      expect(document.title).toBe('Página no encontrada · FormulaBollo');
      expect(document.querySelector('meta[name="robots"]')?.getAttribute('content')).toBe('noindex');
      expect(document.querySelector('link[rel="canonical"]')).toBeNull();
      await harness.navigateByUrl('/home');
      expect(document.querySelector('meta[name="robots"]')).toBeNull();
      expect(document.querySelector('link[rel="canonical"]')?.getAttribute('href')).toBe('https://formulabollo.es/home');
    });
  }

  it('keeps API spelling through real profile query navigations and Total selection', async () => {
    TestBed.inject(SeasonApiService).getSeasonByTeamName = () => of([season]);
    spyOn(TestBed.inject(TeamApiService), 'getInfoTeamByName').and.returnValue(of({
      team: { ...teamPointsFixture.team, name: 'Mercedes' }, totalPoints: 0, victories: 0, podiums: 0,
      poles: 0, fastlaps: 0, averagePosition: 0, racesFinished: 0, penalties: 0,
      bestPosition: 99, constructors: 0, last5Results: []
    }));
    spyOn(TestBed.inject(TeamApiService), 'getllTeamsWithDrivers').and.returnValue(of([]));
    spyOn(TestBed.inject(DriverApiService), 'getDriversByTeamName').and.returnValue(of([]));
    await harness.navigateByUrl('/teams/mercedes?season=3&utm_source=share#top');
    await harness.fixture.whenStable();
    harness.detectChanges();
    expect(document.title).toBe('Mercedes · Temporada 3 · FormulaBollo');
    expect(document.querySelector('link[rel="canonical"]')?.getAttribute('href'))
      .toBe('https://formulabollo.es/teams/Mercedes?season=3');
    expect(document.querySelector('meta[property="og:url"]')?.getAttribute('content'))
      .toBe('https://formulabollo.es/teams/Mercedes?season=3');
    harness.routeNativeElement?.querySelector<HTMLButtonElement>('select-seasons button')?.click();
    await harness.fixture.whenStable();
    expect(document.title).toBe('Mercedes · Total · FormulaBollo');
    expect(document.querySelector('link[rel="canonical"]')?.getAttribute('href'))
      .toBe('https://formulabollo.es/teams/Mercedes');
  });

  for (const url of ['/results/Nadie_Xyz/3', '/results/Melbourne/99']) {
    it(`replaces ${url} with the results list after the API responds`, async () => {
      await harness.navigateByUrl(url);
      expect(document.title).not.toContain('Nadie');
      raceResponse.next([new Race(1, 'Melbourne', '', '', new Date(), season, 1)]);
      await harness.fixture.whenStable();
      harness.detectChanges();
      expect(TestBed.inject(Location).path()).toBe('/results');
      expect(document.title).toBe('Resultados · FormulaBollo');
      expect(document.querySelector('link[rel="canonical"]')?.getAttribute('href')).toBe('https://formulabollo.es/results');
    });
  }

  for (const url of ['/results/Nadie_Xyz/3', '/results/Melbourne/99']) {
    it(`validates ${url} even when Angular reuses the detail component`, async () => {
      await harness.navigateByUrl('/results/Melbourne/3');
      raceResponse.next([new Race(1, 'Melbourne', '', '', new Date(), season, 1)]);
      await harness.fixture.whenStable();
      expect(document.title).toBe('Resultados · Melbourne · Temporada 3 · FormulaBollo');
      await harness.navigateByUrl(url);
      await harness.fixture.whenStable();
      if (url.endsWith('/99')) raceResponse.next([]);
      await harness.fixture.whenStable();
      expect(TestBed.inject(Location).path()).toBe('/results');
      expect(document.title).toBe('Resultados · FormulaBollo');
    });
  }

  it('waits for the new season response when reusing the results detail', async () => {
    await harness.navigateByUrl('/results/Melbourne/3');
    raceResponse.next([new Race(1, 'Melbourne', '', '', new Date(), season, 1)]);
    await harness.fixture.whenStable();
    await harness.navigateByUrl('/results/Melbourne/2');
    await harness.fixture.whenStable();
    expect(TestBed.inject(Location).path()).toBe('/results/Melbourne/2');
    raceResponse.next([new Race(2, 'Melbourne', '', '', new Date(), new Season(2, 'Temporada 2', 2), 1)]);
    await harness.fixture.whenStable();
    expect(document.title).toBe('Resultados · Melbourne · Temporada 2 · FormulaBollo');
    expect(document.querySelector('link[rel="canonical"]')?.getAttribute('href'))
      .toBe('https://formulabollo.es/results/Melbourne/2');
  });
});
