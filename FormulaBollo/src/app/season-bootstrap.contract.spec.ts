import { ApplicationInitStatus, Component, ChangeDetectionStrategy } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Router, RouterOutlet, ROUTES } from '@angular/router';
import { EMPTY, of } from 'rxjs';
import { environment } from '../environments/environment';
import { CacheService } from '../shared/services/cache.service';
import { CacheApiService } from '../shared/services/api/cache-api.service';
import { WebSocketService } from '../shared/services/websocket.service';
import { appConfig } from './app.config';
import { AppComponent } from './app.component';
import { AdminComponent } from './components/admin/admin.component';

@Component({ changeDetection: ChangeDetectionStrategy.Eager,
 template: '<button>Guardar resultados</button>' })
class AdminEditorProbe {
  static creations = 0;
  constructor() { AdminEditorProbe.creations++; }
}

@Component({ changeDetection: ChangeDetectionStrategy.Eager,
 template: '<p>Pagina publica</p>' })
class PublicPageProbe {
  static creations = 0;
  static destructions = 0;
  readonly season = environment.seasonActual;
  constructor() { PublicPageProbe.creations++; }
  ngOnDestroy() { PublicPageProbe.destructions++; }
}

@Component({ imports: [RouterOutlet], changeDetection: ChangeDetectionStrategy.Eager,
 template: '<span>{{ season.name }}</span><router-outlet />' })
class SeasonHolderProbe {
  readonly season = environment.seasonActual;
}

describe('Season bootstrap safety contract', () => {
  const storage = localStorage;
  const url = `${environment.apiUrl}/seasons/actual`;
  const confirmed = { id: 8, name: 'Temporada 8', number: 8, year: '2027' };
  let originalSeason = environment.seasonActual;
  let http: HttpTestingController;
  let status: ApplicationInitStatus;
  let fixture: ComponentFixture<AppComponent> | undefined;

  beforeEach(() => {
    originalSeason = environment.seasonActual;
    AdminEditorProbe.creations = 0;
    PublicPageProbe.creations = 0;
    PublicPageProbe.destructions = 0;
    storage.clear();
    jasmine.clock().install();
    TestBed.configureTestingModule({
      providers: [
        appConfig.providers,
        provideHttpClientTesting(),
        { provide: CacheApiService, useValue: { getCache: () => of(1) } },
        { provide: WebSocketService, useValue: {
          connected$: EMPTY, getMessages: () => EMPTY, closeConnection: () => {}
        } }
      ]
    });
    // Replace the multi provider: a second provideRouter would append routes after
    // production's wildcard and admin guard, hiding the shell under test.
    TestBed.overrideProvider(ROUTES, { useValue: [[
      { path: 'public', component: PublicPageProbe },
      { path: 'parent', component: SeasonHolderProbe, children: [
        { path: 'child', component: PublicPageProbe }
      ] },
      { path: 'admin', component: AdminComponent, children: [
        { path: 'results', component: AdminEditorProbe },
        { path: 'prices', component: AdminEditorProbe }
      ] }
    ]] });
    http = TestBed.inject(HttpTestingController);
    status = TestBed.inject(ApplicationInitStatus);
  });

  afterEach(() => {
    fixture?.destroy();
    fixture = undefined;
    http.verify();
    TestBed.inject(CacheService).clearCache();
    environment.seasonActual = originalSeason;
    storage.clear();
    jasmine.clock().uninstall();
  });

  async function render(path: string) {
    await status.donePromise;
    fixture ??= TestBed.createComponent(AppComponent);
    fixture.detectChanges();
    await TestBed.inject(Router).navigateByUrl(path);
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  function retryControl(root: HTMLElement) {
    return Array.from(root.querySelectorAll<HTMLButtonElement | HTMLAnchorElement>('button, a'))
      .find(control => /reintentar/i.test(control.textContent ?? ''));
  }

  async function expectUnconfirmedUi() {
    const root = await render('/public');
    expect(root.textContent).toContain('Pagina publica');
    expect(root.textContent?.toLowerCase()).withContext('Warning identifies the unconfirmed season')
      .toMatch(/temporada/);
    const retry = retryControl(root);
    expect(retry).withContext('App-wide warning offers Reintentar outside admin').toBeDefined();
    expect(retry?.closest('[hidden], [aria-hidden="true"]')).toBeFalsy();
    expect(retry?.matches(':disabled')).toBeFalse();
    expect(retry?.getClientRects().length ?? 0).withContext('Reintentar is visible').toBeGreaterThan(0);
    // Both child routes share the real admin shell; neither editor may even be created.
    for (const path of ['/admin/results', '/admin/prices']) {
      await render(path);
      expect(AdminEditorProbe.creations).withContext(path).toBe(0);
      expect(root.textContent).not.toContain('Guardar resultados');
      const admin = root.querySelector('app-admin');
      expect(admin).withContext('Admin explains why editing is unavailable').not.toBeNull();
      expect(admin?.textContent?.toLowerCase()).toMatch(/temporada/);
      expect(admin?.textContent?.toLowerCase()).toMatch(/confirm|verific|disponib|bloque|guardar/);
    }
  }

  it('retries one HTTP failure and enables admin without a warning after confirmation', async () => {
    http.expectOne({ method: 'GET', url }).flush(null, { status: 503, statusText: 'Unavailable' });
    const retries = http.match({ method: 'GET', url });
    expect(retries.length).withContext('One retry before falling back').toBe(1);
    retries.forEach(request => request.flush(confirmed));
    const root = await render('/admin/results');
    expect(environment.seasonActual).toEqual(confirmed);
    expect(retryControl(root)).toBeUndefined();
    expect(AdminEditorProbe.creations).toBe(1);
    expect(root.textContent).toContain('Guardar resultados');
  });

  it('recreates the routed view after a manual retry changes the season', async () => {
    http.expectOne(url).flush(null);
    const root = await render('/public');

    retryControl(root)!.click();
    http.expectOne(url).flush(null, { status: 503, statusText: 'Unavailable' });
    http.expectOne(url).flush(null, { status: 503, statusText: 'Unavailable' });
    fixture!.detectChanges();
    expect(PublicPageProbe.creations).toBe(1);

    retryControl(root)!.click();
    http.expectOne(url).flush({ id: 0, number: 8 });
    fixture!.detectChanges();
    expect(PublicPageProbe.creations).toBe(1);

    retryControl(root)!.click();
    http.expectOne(url).flush(confirmed);
    fixture!.detectChanges();
    expect(PublicPageProbe.creations).toBe(2);
    expect(PublicPageProbe.destructions).toBe(1);
    expect(TestBed.inject(Router).url).toBe('/public');
    expect(retryControl(root)).toBeUndefined();
  });

  it('preserves the routed view when a retry confirms the same season', async () => {
    http.expectOne(url).flush(confirmed);
    await render('/public');

    fixture!.componentInstance.retrySeason();
    http.expectOne(url).flush(confirmed);
    fixture!.detectChanges();
    expect(PublicPageProbe.creations).toBe(1);
  });

  it('updates holders when the confirmed season changes only its display fields', async () => {
    const request = http.expectOne(url);
    const root = await render('/parent/child');
    request.flush({ ...environment.seasonActual, name: 'Updated season', year: '2028' });
    fixture!.detectChanges();
    expect(root.textContent).toContain('Updated season');
    expect(PublicPageProbe.creations).toBe(2);
    expect(PublicPageProbe.destructions).toBe(1);
  });

  it('renders the shell and route while the first request is pending, with no warning or reserved banner space', async () => {
    const request = http.expectOne(url);
    expect(status.done).withContext('Angular must not wait for HTTP').toBeTrue();
    // Avoid waiting on donePromise in the red phase: a blocked initializer would hang this test.
    if (!status.done) { request.flush(confirmed); return; }
    const root = await render('/public');
    expect(root.querySelector('app-header')).not.toBeNull();
    expect(root.textContent).toContain('Pagina publica');
    expect(root.querySelector('[aria-label="Estado de la temporada"]')).toBeNull();
    await render('/admin/results');
    expect(AdminEditorProbe.creations).toBe(0);
    expect(root.textContent).not.toContain('No se puede editar ni guardar');
    expect(root.textContent).not.toContain('No se ha podido confirmar');
    request.flush(confirmed);
    fixture!.detectChanges();
    expect(AdminEditorProbe.creations).toBe(1);
  });

  for (const storageAvailable of [true, false]) {
    for (const field of ['id', 'number'] as const) {
      it(`recreates nested season holders when ${field} changes with storage ${storageAvailable}`, async () => {
        const request = http.expectOne(url);
        expect(status.done).toBeTrue();
        if (!status.done) { request.flush(confirmed); return; }
        const root = await render('/parent/child?season=2#details');
        const oldParent = root.querySelector('ng-component');
        const oldSeason = environment.seasonActual;
        const nextSeason = { ...oldSeason, [field]: oldSeason[field] + 1, name: 'New season' };
        if (!storageAvailable) spyOnProperty(window, 'localStorage', 'get').and.throwError('denied');
        request.flush(nextSeason);
        fixture!.detectChanges();
        expect(root.querySelector('ng-component')).not.toBe(oldParent);
        expect(root.textContent).toContain('New season');
        expect(PublicPageProbe.creations).toBe(2);
        expect(PublicPageProbe.destructions).toBe(1);
        expect(TestBed.inject(Router).url).toBe('/parent/child?season=2#details');
        fixture!.componentInstance.retrySeason();
        http.expectOne(url).flush(nextSeason);
        fixture!.detectChanges();
        expect(PublicPageProbe.creations).toBe(2);
      });
    }
  }

  for (const failure of ['HTTP error', 'network error', 'timeout'] as const) {
    it(`retries once then warns globally and blocks admin after repeated ${failure}`, async () => {
      const first = http.expectOne({ method: 'GET', url });
      const fail = (request: typeof first) => {
        if (failure === 'HTTP error') request.flush(null, { status: 503, statusText: 'Unavailable' });
        else if (failure === 'network error') request.error(new ProgressEvent('error'));
        else {
          jasmine.clock().tick(2999);
          expect(request.cancelled).toBeFalse();
          jasmine.clock().tick(1);
          expect(request.cancelled).toBeTrue();
        }
      };
      fail(first);
      const retries = http.match({ method: 'GET', url });
      expect(retries.length).withContext('Exactly one retry').toBe(1);
      retries.forEach(fail);
      http.expectNone(url);
      await expectUnconfirmedUi();
    });
  }

  for (const body of [null, '', {}, { id: 0, number: 4 }, { id: 4, number: -1 },
    { id: 1.5, number: 4 }, { id: 4, number: 2.5 }, { id: '4', number: 4 }, { id: 4 }]) {
    it(`warns globally and blocks admin for invalid season ${JSON.stringify(body)}`, async () => {
      http.expectOne(url).flush(body);
      // Permit validation either before or after retry; an invalid result never confirms a season.
      http.match(url).forEach(request => request.flush(body));
      await expectUnconfirmedUi();
    });
  }
});
