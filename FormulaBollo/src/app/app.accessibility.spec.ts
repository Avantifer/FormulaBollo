import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { afterNextRender, Component, ElementRef, inject, provideZonelessChangeDetection, viewChild } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter, Router, RouterOutlet, Routes } from '@angular/router';
import { MessageService } from 'primeng/api';
import { Subject } from 'rxjs';
import { environment } from '../environments/environment';
import { CacheService } from '../shared/services/cache.service';
import { WebSocketService } from '../shared/services/websocket.service';
import { AppComponent } from './app.component';

@Component({ template: '<h1 id="section">Página de prueba</h1>' })
class AccessiblePageComponent {}

@Component({
  imports: [RouterOutlet],
  template: '<label>Carrera <select aria-label="Carrera"><option>Monza</option></select></label><router-outlet />'
})
class PersistentPageComponent {}

@Component({ template: '<h1 #heading tabindex="-1">Iniciar sesión</h1>' })
class SelfFocusingPageComponent {
  private readonly heading = viewChild.required<ElementRef<HTMLElement>>('heading');

  constructor() {
    afterNextRender(() => this.heading().nativeElement.focus());
  }
}

describe('AppComponent accessible navigation', () => {
  let fixture: ComponentFixture<AppComponent>;
  let router: Router;
  let http: HttpTestingController;
  let originalTitle: string;
  let originalFocus: HTMLElement | null;
  let originalStorage: [string, string][];
  let originalDark: boolean;
  let originalSeason: typeof environment.seasonActual;
  let originalScroll: { left: number; top: number };
  const testRoutes: Routes = [
    { path: 'entry', component: AccessiblePageComponent, canActivate: [() => inject(Router).parseUrl('/home')] },
    { path: 'home', component: AccessiblePageComponent, title: 'Inicio | FormulaBollo' },
    { path: 'drivers', loadComponent: async () => AccessiblePageComponent, title: 'Pilotos | FormulaBollo' },
    { path: 'teams', component: AccessiblePageComponent, title: 'Escuderías | FormulaBollo' },
    { path: 'teams/:name', component: AccessiblePageComponent, title: 'Escudería | FormulaBollo' },
    { path: 'login', loadComponent: async () => SelfFocusingPageComponent, title: 'Iniciar sesión | FormulaBollo' },
    {
      path: 'results', component: PersistentPageComponent,
      children: [
        { path: 'first', component: AccessiblePageComponent, title: 'Primera carrera | FormulaBollo' },
        { path: 'second', component: AccessiblePageComponent, title: 'Segunda carrera | FormulaBollo' }
      ]
    }
  ];

  beforeEach(() => {
    originalTitle = document.title;
    originalFocus = document.activeElement as HTMLElement | null;
    originalStorage = Object.entries(localStorage);
    originalDark = document.documentElement.classList.contains('dark');
    originalSeason = environment.seasonActual;
    originalScroll = { left: window.scrollX, top: window.scrollY };
    localStorage.clear();
    TestBed.configureTestingModule({
      imports: [AppComponent],
      providers: [
        provideZonelessChangeDetection(), provideHttpClient(), provideHttpClientTesting(),
        provideRouter(testRoutes), MessageService,
        { provide: WebSocketService, useValue: {
          connected$: new Subject<void>(), getMessages: () => new Subject<number>(), closeConnection: () => {}
        } }
      ]
    });
    router = TestBed.inject(Router);
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(AppComponent);
    fixture.detectChanges();
    http.expectOne(request => request.url.endsWith('/cache/current')).flush(1);
  });

  afterEach(() => {
    try {
      fixture.destroy();
      http.verify();
    } finally {
      TestBed.inject(CacheService).clearCache();
      localStorage.clear();
      for (const [key, value] of originalStorage) localStorage.setItem(key, value);
      document.title = originalTitle;
      document.documentElement.classList.toggle('dark', originalDark);
      environment.seasonActual = originalSeason;
      originalFocus?.focus({ preventScroll: true });
      window.scrollTo(originalScroll);
    }
  });

  async function navigate(url: string): Promise<void> {
    await router.navigateByUrl(url);
    await fixture.whenStable();
  }

  function main(): HTMLElement {
    return fixture.nativeElement.querySelector('main');
  }

  function headerLink(): HTMLAnchorElement {
    return fixture.nativeElement.querySelector('header a');
  }

  function announcement(): HTMLElement {
    const region = fixture.nativeElement.querySelector('.sr-only[aria-live="polite"][aria-atomic="true"]');
    expect(region).withContext('A polite, atomic live region must exist outside main').not.toBeNull();
    return region;
  }

  function expectAnnouncement(title: string): void {
    const region = announcement();
    expect(region?.textContent?.trim()).toBe(title);
    expect(main().contains(region)).toBeFalse();
  }

  it('puts the skip link before toast controls and focuses #main without navigating or default anchor scrolling', async () => {
    await navigate('/drivers');
    TestBed.inject(MessageService).add({ severity: 'error', detail: 'Error de prueba', sticky: true });
    await fixture.whenStable();
    const root: HTMLElement = fixture.nativeElement;
    const link = root.querySelector<HTMLAnchorElement>('a[href="#main"]');
    expect(link).not.toBeNull();
    if (!link) return;
    expect(link.textContent?.trim()).toBe('Saltar al contenido');
    expect(main().id).toBe('main');
    expect(main().getAttribute('tabindex')).toBe('-1');
    expect(main().parentElement?.firstElementChild).toBe(link);
    expect(root.querySelector('p-toast button')).not.toBeNull();
    const focusable = Array.from(root.querySelectorAll<HTMLElement>('a[href], button, input, select, textarea, [tabindex]'))
      .filter(element => element.tabIndex >= 0);
    expect(focusable[0]).toBe(link);

    const url = router.url;
    const focus = spyOn(main(), 'focus').and.callThrough();
    const scroll = spyOn(main(), 'scrollIntoView');
    const event = new MouseEvent('click', { bubbles: true, cancelable: true });
    link.dispatchEvent(event);
    await fixture.whenStable();
    expect(event.defaultPrevented).toBeTrue();
    expect(document.activeElement).toBe(main());
    expect(focus).toHaveBeenCalledWith({ preventScroll: true });
    expect(scroll).toHaveBeenCalled();
    expect(router.url).toBe(url);
  });

  it('hides the skip link offscreen until focus, then shows it fixed above navigation and toasts', async () => {
    await navigate('/home');
    const link = fixture.nativeElement.querySelector('a[href="#main"]') as HTMLAnchorElement | null;
    expect(link).not.toBeNull();
    if (!link) return;
    expect(link.getBoundingClientRect().bottom).toBeLessThanOrEqual(0);
    link.focus();
    expect(document.activeElement).toBe(link);
    expect(link.getBoundingClientRect().top).toBeGreaterThanOrEqual(0);
    expect(getComputedStyle(link).position).toBe('fixed');
    expect(Number(getComputedStyle(link).zIndex)).toBeGreaterThan(40);
  });

  for (const initialUrl of ['/home', '/entry']) {
    it(`leaves focus and the announcement untouched on initial navigation to ${initialUrl}`, async () => {
      headerLink().focus();
      const focused = document.activeElement;
      await navigate(initialUrl);
      expect(document.activeElement).toBe(focused);
      expectAnnouncement('');
    });
  }

  for (const source of ['header', 'body']) {
    it(`focuses main without scrolling and announces the rendered page title when leaving ${source}`, async () => {
      await navigate('/home');
      headerLink().focus();
      if (source === 'body') headerLink().blur();
      expect(document.activeElement).toBe(source === 'body' ? document.body : headerLink());
      const focus = spyOn(main(), 'focus').and.callThrough();
      const scroll = spyOn(main(), 'scrollIntoView');
      await navigate('/drivers');
      expect(document.activeElement).toBe(main());
      expect(focus).toHaveBeenCalledWith({ preventScroll: true });
      expect(scroll).not.toHaveBeenCalled();
      expect(document.title).toBe('Pilotos | FormulaBollo');
      expectAnnouncement(document.title);
      await navigate('/teams');
      expectAnnouncement('Escuderías | FormulaBollo');
      await navigate('/drivers');
      expectAnnouncement('Pilotos | FormulaBollo');
      expect(getComputedStyle(main()).outlineStyle).toBe('none');
    });
  }

  it('keeps focus on a surviving control inside main while announcing the next path', async () => {
    await navigate('/results/first');
    const select: HTMLSelectElement = main().querySelector('select')!;
    select.focus();
    await navigate('/results/second');
    expect(document.activeElement).toBe(select);
    expectAnnouncement(document.title);
  });

  it('keeps focus on a heading focused by the lazy destination and announces its title', async () => {
    await navigate('/home');
    headerLink().focus();
    await navigate('/login');
    expect(document.activeElement).toBe(main().querySelector('h1'));
    expectAnnouncement('Iniciar sesión | FormulaBollo');
  });

  for (const source of ['main', 'header']) {
    it(`does nothing for query-only navigation with focus in ${source}`, async () => {
      await navigate('/home');
      await navigate('/results/first');
      const focused = source === 'main' ? main().querySelector('select')! : headerLink();
      focused.focus();
      await router.navigate([], { queryParams: { season: 2 }, replaceUrl: true });
      await fixture.whenStable();
      expect(document.activeElement).toBe(focused);
      expectAnnouncement('Primera carrera | FormulaBollo');
    });
  }

  it('does nothing for fragment-only and matrix-only navigation', async () => {
    await navigate('/home');
    headerLink().focus();
    await navigate('/home#section');
    expect(document.activeElement).toBe(headerLink());
    expectAnnouncement('');
    await navigate('/home;season=2');
    expect(document.activeElement).toBe(headerLink());
    expectAnnouncement('');
  });

  it('announces a new path with a fragment while leaving focus for the anchor', async () => {
    await navigate('/home');
    headerLink().focus();
    await navigate('/drivers#section');
    expect(document.activeElement).toBe(headerLink());
    expectAnnouncement('Pilotos | FormulaBollo');
  });

  it('updates the live region again when consecutive paths have the same title', async () => {
    await navigate('/home');
    await navigate('/teams/ferrari');
    const region = announcement();
    if (!region) return;
    const mutations: MutationRecord[] = [];
    const observer = new MutationObserver(records => mutations.push(...records));
    observer.observe(region, { subtree: true, childList: true, characterData: true });
    try {
      await navigate('/teams/mclaren');
      expectAnnouncement('Escudería | FormulaBollo');
      expect(mutations.length).toBeGreaterThan(0);
    } finally {
      observer.disconnect();
    }
  });
});
