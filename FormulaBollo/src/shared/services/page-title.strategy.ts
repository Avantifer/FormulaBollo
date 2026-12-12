import { inject, Injectable } from '@angular/core';
import { DOCUMENT } from '@angular/common';
import { Meta, Title } from '@angular/platform-browser';
import { RouterStateSnapshot, TitleStrategy } from '@angular/router';
import { environment } from '../../environments/environment';
import { normalizeRouteName } from './utils.service';

export function driverSeasonTitle(name: string, season: number): string {
  return `${name} · ${season ? `Temporada ${season}` : 'Total'} · FormulaBollo`;
}

export const teamSeasonTitle = driverSeasonTitle;

const origin = 'https://formulabollo.es';
const genericDescription = 'FormulaBollo: clasificaciones, resultados, estadísticas y Fantasy de nuestra liga de Fórmula 1.';
const descriptions: Record<string, string> = {
  home: 'Sigue la actualidad, las clasificaciones y las últimas carreras de FormulaBollo.',
  drivers: 'Consulta los pilotos de FormulaBollo, sus puntos y su clasificación.',
  teams: 'Consulta las escuderías de FormulaBollo, sus pilotos y su clasificación.',
  results: 'Consulta el calendario y los resultados de las carreras de FormulaBollo.',
  statute: 'Conoce el reglamento y las normas de competición de FormulaBollo.',
  statistics: 'Explora las estadísticas, victorias y récords de FormulaBollo.',
  admin: 'Administración de carreras y resultados de FormulaBollo.',
  fantasy: 'Crea tu equipo y compite en el Fantasy de FormulaBollo.',
  'fantasy/login': 'Inicia sesión para gestionar tu equipo Fantasy de FormulaBollo.',
  'fantasy/register': 'Regístrate para participar en el Fantasy de FormulaBollo.',
  'fantasy/confirmEmail': 'Confirma tu correo para participar en el Fantasy de FormulaBollo.',
  'fantasy/recoverPassword': 'Recupera el acceso a tu cuenta de FormulaBollo.',
  'fantasy/clasification': 'Consulta la clasificación del Fantasy de FormulaBollo.',
  'fantasy/team': 'Consulta y gestiona tu equipo Fantasy de FormulaBollo.',
  '**': 'La página que buscas no existe o ha cambiado de dirección.'
};

type LoadedPage = { section: 'drivers' | 'teams' | 'results'; requestedName: string; name: string; season: number };

@Injectable({ providedIn: 'root' })
export class PageTitleStrategy extends TitleStrategy {
  private readonly title = inject(Title);
  private readonly meta = inject(Meta);
  private readonly document = inject(DOCUMENT);
  private loadedPage?: LoadedPage;

  // Components publish validated API names here; this is the only owner of page metadata.
  setLoadedPage(section: LoadedPage['section'], requestedName: string, name: string, season: number): void {
    this.loadedPage = { section, requestedName, name, season };
    this.renderLoadedPage(this.loadedPage);
  }

  override updateTitle(snapshot: RouterStateSnapshot): void {
    const pageTitle = this.buildTitle(snapshot);
    let route = snapshot.root;
    while (route.firstChild) route = route.firstChild;
    const path = route.routeConfig?.path ?? '';
    const section = path.split('/')[0];
    const requestedName = normalizeRouteName(route.paramMap.get('name') ?? '');
    const loaded = this.loadedPage;
    if (loaded && loaded.section === section && loaded.requestedName.toLowerCase() === requestedName.toLowerCase()
      && (section !== 'results' || loaded.season === Number(route.paramMap.get('season')))) {
      const season = route.queryParamMap.get('season');
      this.renderLoadedPage({ ...loaded, season: section === 'results' ? loaded.season
        : season && /^\d+$/.test(season) ? Number(season) : 0 });
      return;
    }
    this.loadedPage = undefined;
    const dynamic = path.includes(':name');
    const canonicalPath = snapshot.url.split(/[?#]/)[0].split(';')[0];
    const season = Number(route.queryParamMap.get('season'));
    const seasonQuery = ['drivers', 'teams', 'results'].includes(path) && Number.isSafeInteger(season)
      && season > 0 && season !== environment.seasonActual.number ? `?season=${season}` : '';
    const descriptionKey = path.replace(/\/:token$/, '');
    this.render(pageTitle ? `${pageTitle} · FormulaBollo` : 'FormulaBollo',
      descriptions[descriptionKey] ?? descriptions[section] ?? genericDescription,
      path === '**' || dynamic ? undefined : origin + (canonicalPath === '/' ? '/home' : canonicalPath) + seasonQuery);
  }

  private renderLoadedPage(page: LoadedPage): void {
    const name = encodeURIComponent(page.name.trim().replaceAll(' ', '_'));
    const season = page.season ? `Temporada ${page.season}` : 'Total';
    const title = page.section === 'results' ? `Resultados · ${page.name} · ${season} · FormulaBollo`
      : driverSeasonTitle(page.name, page.season);
    const description = page.section === 'results'
      ? `Resultados de ${page.name} en la temporada ${page.season} de FormulaBollo: pilotos, equipos y penalizaciones.`
      : `${page.section === 'drivers' ? 'Estadísticas y resultados de' : 'Pilotos, estadísticas y resultados de'} ${page.name} en FormulaBollo · ${season}.`;
    const path = `/${page.section}/${name}` + (page.section === 'results' ? `/${page.season}`
      : page.season ? `?season=${page.season}` : '');
    this.render(title, description, origin + path);
  }

  private render(title: string, description: string, canonicalUrl?: string): void {
    this.title.setTitle(title);
    this.meta.updateTag({ name: 'description', content: description });
    this.meta.updateTag({ property: 'og:title', content: title });
    this.meta.updateTag({ property: 'og:description', content: description });
    const canonical = this.document.head.querySelector<HTMLLinkElement>('link[rel="canonical"]');
    if (!canonicalUrl) {
      canonical?.remove();
      this.meta.removeTag('property="og:url"');
      return;
    }
    const link = canonical ?? this.document.createElement('link');
    link.rel = 'canonical';
    link.href = canonicalUrl;
    if (!canonical) this.document.head.appendChild(link);
    this.meta.updateTag({ property: 'og:url', content: canonicalUrl });
  }
}
