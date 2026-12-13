import { Component, provideZonelessChangeDetection } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Title } from '@angular/platform-browser';
import { provideRouter, Router, TitleStrategy } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { routes } from '../../app/app.routes';
import { PageTitleStrategy, teamSeasonTitle } from './page-title.strategy';
import { environment } from '../../environments/environment';

@Component({ template: '' })
class PageComponent {}

describe('profile season titles', () => {
  it('formats team titles for a season and Total', () => {
    expect(teamSeasonTitle('McLaren', 3)).toBe('McLaren · Temporada 3 · FormulaBollo');
    expect(teamSeasonTitle('McLaren', 0)).toBe('McLaren · Total · FormulaBollo');
  });
});

describe('PageTitleStrategy', () => {
  let harness: RouterTestingHarness;
  let title: Title;
  let previousTitle: string;

  beforeEach(async () => {
    TestBed.configureTestingModule({
      providers: [
        provideZonelessChangeDetection(),
        provideRouter([
          { path: '', redirectTo: 'home', pathMatch: 'full' as const },
          // Exercise the real route titles and resolvers without page HTTP or guards.
          ...routes.filter(route => route.path !== '').map(route => ({ path: route.path, title: route.title, component: PageComponent })),
          { path: 'untitled', component: PageComponent }
        ].sort((a, b) => a.path === '**' ? 1 : b.path === '**' ? -1 : 0)),
        { provide: TitleStrategy, useExisting: PageTitleStrategy }
      ]
    });
    title = TestBed.inject(Title);
    previousTitle = title.getTitle();
    harness = await RouterTestingHarness.create();
  });

  afterEach(() => title.setTitle(previousTitle));

  it('canonicalizes the root to home', async () => {
    await harness.navigateByUrl('/');
    expect(document.querySelector('link[rel="canonical"]')?.getAttribute('href')).toBe('https://formulabollo.es/home');
  });

  for (const path of ['drivers', 'teams', 'results']) {
    it(`keeps only a content-changing season in the ${path} canonical`, async () => {
      const historical = environment.seasonActual.number + 1;
      await harness.navigateByUrl(`/${path}?season=${historical}&utm_source=share&teams=Ferrari#top`);
      expect(document.querySelector('link[rel="canonical"]')?.getAttribute('href'))
        .toBe(`https://formulabollo.es/${path}?season=${historical}`);
      await harness.navigateByUrl(`/${path}?season=${environment.seasonActual.number}`);
      expect(document.querySelector('link[rel="canonical"]')?.getAttribute('href')).toBe(`https://formulabollo.es/${path}`);
    });
  }

  it('updates one absolute canonical and matching social metadata on navigation', async () => {
    await harness.navigateByUrl('/home?utm_source=share#top');
    expect(document.querySelectorAll('link[rel="canonical"]').length).toBe(1);
    expect(document.querySelector('link[rel="canonical"]')?.getAttribute('href')).toBe('https://formulabollo.es/home');
    const homeDescription = document.querySelector('meta[name="description"]')?.getAttribute('content');
    await harness.navigateByUrl('/statute?season=3');
    const description = document.querySelector('meta[name="description"]')?.getAttribute('content');
    expect(description).toBeTruthy();
    expect(description).not.toBe(homeDescription);
    expect(document.querySelector('meta[property="og:description"]')?.getAttribute('content')).toBe(description);
    expect(document.querySelector('meta[property="og:title"]')?.getAttribute('content')).toBe(title.getTitle());
    expect(document.querySelector('meta[property="og:url"]')?.getAttribute('content')).toBe('https://formulabollo.es/statute');
    expect(document.querySelectorAll('link[rel="canonical"]').length).toBe(1);
  });

  it('removes canonical and social URL on unknown routes and restores them on leaving', async () => {
    await harness.navigateByUrl('/home');
    await harness.navigateByUrl('/missing');
    expect(document.querySelector('link[rel="canonical"]')).toBeNull();
    expect(document.querySelector('meta[property="og:url"]')).toBeNull();
    await harness.navigateByUrl('/teams');
    expect(document.querySelector('link[rel="canonical"]')?.getAttribute('href')).toBe('https://formulabollo.es/teams');
  });

  for (const [url, expected] of [
    ['/home', 'Inicio'], ['/drivers', 'Pilotos'], ['/teams', 'Escuderías'],
    ['/results', 'Resultados'], ['/statute', 'Estatuto'], ['/statistics', 'Estadísticas'],
    ['/admin', 'Administración'], ['/fantasy', 'Fantasy'], ['/fantasy/login', 'Iniciar sesión'],
    ['/fantasy/register', 'Registro'], ['/fantasy/recoverPassword/token', 'Recuperar contraseña'],
    ['/fantasy/clasification', 'Clasificación Fantasy'], ['/fantasy/team', 'Tu equipo'],
    ['/teams/Aston_Martin', 'Escudería'],
    ['/results/Marina_Bay__/12', 'Resultados'],
    ['/missing', 'Página no encontrada']
  ]) {
    it(`sets the title for ${url}`, async () => {
      await harness.navigateByUrl(url);
      expect(title.getTitle()).toBe(`${expected} · FormulaBollo`);
    });
  }

  it('falls back to the brand when the route has no title', async () => {
    await harness.navigateByUrl('/untitled');
    expect(title.getTitle()).toBe('FormulaBollo');
  });

  it('keeps driver season titles through query navigation and restores the next page title', async () => {
    await harness.navigateByUrl('/drivers/Fernando_Alonso?season=3');
    expect(title.getTitle()).toBe('Piloto · FormulaBollo');
    expect(document.querySelector('link[rel="canonical"]')).toBeNull();
    TestBed.inject(PageTitleStrategy).setLoadedPage('drivers', 'Fernando Alonso', 'Fernando Alonso', 3);
    expect(title.getTitle()).toBe('Fernando Alonso · Temporada 3 · FormulaBollo');
    await TestBed.inject(Router).navigate([], { queryParams: { season: 4 } });
    expect(title.getTitle()).toBe('Fernando Alonso · Temporada 4 · FormulaBollo');
    await harness.navigateByUrl('/drivers/Fernando_Alonso');
    expect(title.getTitle()).toBe('Fernando Alonso · Total · FormulaBollo');
    await harness.navigateByUrl('/teams');
    expect(title.getTitle()).toBe('Escuderías · FormulaBollo');
  });

  for (const [section, name] of [['drivers', 'Moraga'], ['teams', 'McLaren']] as const) {
    it(`keeps the loaded ${section} title through query navigation with a leading space`, async () => {
      await harness.navigateByUrl(`/${section}/%20${name}?season=3`);
      TestBed.inject(PageTitleStrategy).setLoadedPage(section, name, name, 3);
      await TestBed.inject(Router).navigate([], { queryParams: { season: 4 } });
      expect(title.getTitle()).toBe(`${name} · Temporada 4 · FormulaBollo`);
    });
  }

  it('uses the deepest available title, including an admin parent', async () => {
    TestBed.inject(Router).resetConfig([
      { path: 'admin', title: 'Administración', children: [
        { path: 'results', component: PageComponent },
        { path: 'child', title: 'Detalle', component: PageComponent }
      ] }
    ]);
    await harness.navigateByUrl('/admin/results');
    expect(title.getTitle()).toBe('Administración · FormulaBollo');
    await harness.navigateByUrl('/admin/child');
    expect(title.getTitle()).toBe('Detalle · FormulaBollo');
  });

  for (const [path, expected] of [['results', 'Resultados'], ['penalties', 'Penalizaciones'], ['sprints', 'Sprints']]) {
    it(`uses the Spanish admin child title for ${path}`, async () => {
      const admin = routes.find(route => route.path === 'admin')!;
      TestBed.inject(Router).resetConfig([{
        path: admin.path, title: admin.title,
        children: admin.children!.filter(route => route.path === path)
          .map(route => ({ path: route.path, title: route.title, component: PageComponent })),
      }]);
      await harness.navigateByUrl(`/admin/${path}`);
      expect(title.getTitle()).toBe(`${expected} · FormulaBollo`);
    });
  }

  it('keeps team season titles through query navigation and restores the list title', async () => {
    await harness.navigateByUrl('/teams/Aston_Martin?season=3');
    expect(title.getTitle()).toBe('Escudería · FormulaBollo');
    TestBed.inject(PageTitleStrategy).setLoadedPage('teams', 'Aston Martin', 'Aston Martin', 3);
    expect(title.getTitle()).toBe('Aston Martin · Temporada 3 · FormulaBollo');
    await TestBed.inject(Router).navigate([], { queryParams: { season: 4 } });
    expect(title.getTitle()).toBe('Aston Martin · Temporada 4 · FormulaBollo');
    await harness.navigateByUrl('/teams/Aston_Martin');
    expect(title.getTitle()).toBe('Aston Martin · Total · FormulaBollo');
    await harness.navigateByUrl('/teams');
    expect(title.getTitle()).toBe('Escuderías · FormulaBollo');
  });
});
