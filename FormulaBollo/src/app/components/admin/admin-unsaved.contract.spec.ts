import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting, TestRequest } from '@angular/common/http/testing';
import { provideZonelessChangeDetection } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { AbstractControl } from '@angular/forms';
import { By } from '@angular/platform-browser';
import { NavigationEnd, provideRouter, Router } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { MessageService } from 'primeng/api';
import { DatePicker } from 'primeng/datepicker';
import { filter, firstValueFrom } from 'rxjs';
import { environment } from '../../../environments/environment';
import { SelectDriversComponent } from '../../../shared/components/select-drivers/select-drivers.component';
import { SelectPenaltySeveritiesComponent } from '../../../shared/components/select-penalty-severities/select-penalty-severities.component';
import { SelectRacesComponent } from '../../../shared/components/select-races/select-races.component';
import { Race } from '../../../shared/models/race';
import { authInterceptor, withSession } from '../../../shared/services/auth.interceptor';
import { AuthJWTService } from '../../../shared/services/authJWT.service';
import { CacheService } from '../../../shared/services/cache.service';
import { ImageService } from '../../../shared/services/image.service';
import { SeasonBootstrapService } from '../../../shared/services/season-bootstrap.service';
import { driverPointsFixture } from '../../../testing/component-test-providers';
import { routes } from '../../app.routes';

type Screen = 'results' | 'sprints' | 'prices' | 'penalties';
type Selection = 'race' | 'driver' | 'severity';

describe('N10: cambios sin guardar en las rutas reales de administración', () => {
  const ana = { ...driverPointsFixture.driver, id: 11, name: 'Ana' };
  const bea = { ...ana, id: 12, name: 'Bea' };
  const carla = { ...ana, id: 13, name: 'Carla' };
  const race = new Race(71, 'GP Uno', '', '', '2026-05-01T12:00:00Z', environment.seasonActual, 0);
  const otherRace = { ...race, id: 72, name: 'GP Dos', dateStart: '2026-05-08T12:00:00Z' };
  const severity = { id: 1, severity: 'Aviso' };
  const otherSeverity = { id: 2, severity: 'Grave' };
  const prices = {
    drivers: [
      { id: ana.id, name: ana.name, storedPrice: 6_000_000, suggestedPrice: 5_000_000 },
      { id: bea.id, name: bea.name, storedPrice: null, suggestedPrice: 7_000_000 },
      { id: carla.id, name: carla.name, storedPrice: null, suggestedPrice: null },
    ],
    teams: [],
  };
  const draft = '  Texto editado  \nOtra sanción';
  let harness: RouterTestingHarness | undefined;
  let http: HttpTestingController;
  let router: Router;
  let messages: jasmine.Spy;

  beforeEach(async () => {
    harness = undefined;
    localStorage.clear();
    localStorage.setItem('auth', 'admin-session');
    await TestBed.configureTestingModule({ providers: [
      provideZonelessChangeDetection(),
      provideHttpClient(withInterceptors([authInterceptor])), provideHttpClientTesting(),
      provideRouter(routes), MessageService,
      { provide: ImageService, useFactory: () => Object.assign(new ImageService(), {
        getImageUrl: () => 'assets/test.png', getSrcset: () => null,
      }) },
    ] }).compileComponents();
    // Keep real session clearing on 401; only JWT validation is outside this contract.
    spyOn(TestBed.inject(AuthJWTService), 'checkAdmin').and.returnValue(true);
    spyOn(TestBed.inject(AuthJWTService), 'isLogged').and.callFake(() => localStorage.getItem('auth') !== null);
    spyOn(console, 'error');
    http = TestBed.inject(HttpTestingController);
    router = TestBed.inject(Router);
    messages = spyOn(TestBed.inject(MessageService), 'add').and.callThrough();
    TestBed.inject(CacheService).updateVersion(41);
    TestBed.inject(SeasonBootstrapService).load().subscribe();
    http.expectOne(request => request.url.endsWith('/seasons/actual')).flush(environment.seasonActual);
  });

  afterEach(() => {
    // Always remove window listeners, including when a missing dialog fails an assertion.
    harness?.fixture.destroy();
    http.verify({ ignoreCancelled: true });
    TestBed.inject(CacheService).clearCache();
    localStorage.clear();
  });

  async function render(): Promise<void> {
    for (let turn = 0; turn < 12; turn++) await Promise.resolve();
    harness!.detectChanges();
    // Includes the severity child's automatic setTimeout. Do not await whenStable:
    // a navigation waiting for the user's answer is intentionally still pending.
    await new Promise<void>(resolve => setTimeout(resolve, 0));
    harness!.detectChanges();
  }

  function root(): HTMLElement { return harness!.routeNativeElement!; }
  function raceControl(): AbstractControl {
    return (harness!.fixture.debugElement.query(By.directive(SelectRacesComponent))
      .componentInstance as SelectRacesComponent).racesForm.get('race')!;
  }
  function driverControls(): SelectDriversComponent[] {
    return harness!.fixture.debugElement.queryAll(By.directive(SelectDriversComponent))
      .map(element => element.componentInstance as SelectDriversComponent);
  }
  function positionControl(index = 1): AbstractControl {
    return (harness!.fixture.debugElement.queryAll(By.css('[data-testid="classified-grid"] select-drivers'))[index]
      .componentInstance as SelectDriversComponent).driversForm.get('driver')!;
  }
  function combobox(kind: Selection): HTMLElement {
    const selector = kind === 'race' ? 'select-races' : kind === 'driver'
      ? 'select-drivers' : 'select-penalty-severities';
    return root().querySelector<HTMLElement>(`${selector} [role="combobox"]`)!;
  }
  function displayedSelection(kind: Selection): string {
    return combobox(kind).textContent?.trim() ?? '';
  }
  async function chooseOption(kind: Selection, label: string): Promise<void> {
    // Settle zoneless rendering before clicking and let the overlay render across frames.
    // Only wait for stability before selecting: the selection can open a confirmation.
    await harness!.fixture.whenStable();
    harness!.fixture.detectChanges();
    const field = combobox(kind);
    field.click();
    harness!.fixture.detectChanges();
    await harness!.fixture.whenStable();
    await new Promise<void>(resolve => requestAnimationFrame(() => requestAnimationFrame(() => resolve())));
    harness!.fixture.detectChanges();
    expect(field.getAttribute('aria-expanded')).toBe('true');
    const list = document.getElementById(field.getAttribute('aria-controls')!);
    const option = Array.from(list?.querySelectorAll<HTMLElement>('[role="option"]') ?? [])
      .find(element => element.textContent?.trim() === label);
    expect(option).withContext(`Opción visible: ${label}`).toBeDefined();
    option!.click();
    await render();
  }
  function selection(kind: Selection): { control: AbstractControl; previous: unknown; next: unknown; parameter: string } {
    if (kind === 'race') return { control: raceControl(), previous: race, next: otherRace, parameter: 'raceId' };
    if (kind === 'driver') return {
      control: driverControls()[0].driversForm.get('driver')!, previous: ana, next: bea, parameter: 'driverId',
    };
    return {
      control: (harness!.fixture.debugElement.query(By.directive(SelectPenaltySeveritiesComponent))
        .componentInstance as SelectPenaltySeveritiesComponent).penaltySeveritiesForm.get('penaltySeverity')!,
      previous: severity, next: otherSeverity, parameter: 'severityId',
    };
  }
  function load(screen: Screen): TestRequest {
    const endpoint = screen === 'prices' ? '/fantasy/adminPrices' : screen === 'penalties'
      ? '/penalties/perDriverPerRace' : screen === 'sprints' ? '/sprints/race' : '/results/raceByPilots';
    return http.expectOne(request => request.method === 'GET' && request.url.endsWith(endpoint));
  }
  function rows(screen: Screen) {
    return [
      { race, driver: ana, position: { id: 1, positionNumber: 1, points: 25 }, ...(screen === 'sprints' ? {} : { fastlap: 1, pole: 1 }) },
      { race, driver: carla, position: null, ...(screen === 'sprints' ? {} : { fastlap: 0, pole: 0 }) },
    ];
  }
  async function open(screen: Screen, options: { noDriver?: boolean; failed?: boolean; empty?: boolean } = {}): Promise<void> {
    harness = await RouterTestingHarness.create(`/admin/${screen}`);
    await render();
    http.expectOne(request => request.url.endsWith('/races/all')).flush([race, otherRace]);
    await render();
    if (screen === 'penalties') {
      http.expectOne(request => request.url.endsWith('/penalties/totalPerDriver')).flush([]);
      http.expectOne(request => request.url.endsWith('/penaltiesSeverity/all')).flush([severity, otherSeverity]);
      http.match(request => request.url.endsWith('/drivers/all')).forEach(request => request.flush([ana, bea, carla]));
      await render();
      expect(selection('driver').control.value).toBeNull();
      expect(selection('severity').control.value.id).toBe(severity.id);
      if (options.noDriver) return;
      selection('driver').control.setValue(ana);
      await render();
      const request = load(screen);
      if (options.failed) request.flush('Error al cargar', { status: 500, statusText: 'Server Error' });
      else request.flush([{ reason: 'Motivo cargado' }]);
    } else {
      load(screen).flush(screen === 'prices' ? prices : options.empty ? [] : rows(screen), {
        headers: { 'X-Results-Version': 'v1' },
      });
      await render();
      // Resolve the real child requests AFTER loading rows, so setValue/reset outputs run.
      http.match(request => request.url.endsWith('/drivers/all')).forEach(request => request.flush([ana, bea, carla]));
    }
    await render();
  }
  function input(): HTMLInputElement { return root().querySelector<HTMLInputElement>('#drivers-11')!; }
  function textarea(): HTMLTextAreaElement { return root().querySelector('textarea')!; }
  function type(field: HTMLInputElement | HTMLTextAreaElement, value: string): void {
    field.value = value;
    field.dispatchEvent(new Event('input', { bubbles: true }));
  }
  async function edit(screen: Screen): Promise<void> {
    if (screen === 'prices') type(input(), '12000000');
    else if (screen === 'penalties') type(textarea(), draft);
    else positionControl().setValue(bea);
    await render();
  }
  function expectDraft(screen: Screen): void {
    if (screen === 'prices') expect(input().value).toBe('12000000');
    else if (screen === 'penalties') expect(textarea().value).toBe(draft);
    else expect(positionControl().value?.id).toBe(bea.id);
  }
  function dialog(): HTMLElement | undefined {
    return Array.from(document.querySelectorAll<HTMLElement>('[role="dialog"]'))
      .find(element => element.textContent?.includes('Cambios sin guardar'));
  }
  function expectDialog(): HTMLElement | undefined {
    const element = dialog();
    expect(element).withContext('p-dialog Cambios sin guardar visible antes de descartar').toBeDefined();
    if (element) {
      expect(element.closest('p-dialog')).not.toBeNull();
      expect(element.getAttribute('aria-modal')).toBe('true');
      expect(Array.from(element.querySelectorAll('button')).map(button => button.textContent?.trim()))
        .toEqual(jasmine.arrayContaining(['Cancelar', 'Descartar cambios']));
    }
    return element;
  }
  function click(label: string, scope: ParentNode = root()): void {
    const button = Array.from(scope.querySelectorAll<HTMLButtonElement>('button'))
      .find(element => element.textContent?.trim() === label);
    expect(button).withContext(`Botón ${label}`).toBeDefined();
    button?.click();
  }
  function save(screen: Screen): TestRequest {
    click(screen === 'prices' ? 'Guardar precios' : screen === 'penalties' ? 'Guardar Penalizaciones'
      : screen === 'sprints' ? 'Guardar Sprints' : 'Guardar Resultados');
    return http.expectOne(request => request.method === 'PUT');
  }
  function unload(): Event {
    const event = new Event('beforeunload', { cancelable: true });
    const previous = window.onbeforeunload;
    try {
      // Karma treats its own beforeunload handler as a full page reload.
      window.onbeforeunload = null;
      window.dispatchEvent(event);
    } finally {
      window.onbeforeunload = previous;
    }
    return event;
  }

  for (const screen of ['results', 'sprints', 'prices', 'penalties'] as const) {
    for (const kind of (screen === 'penalties' ? ['race', 'driver', 'severity'] : ['race']) as Selection[]) {
      it(`${screen}: seleccionar ${kind} con el ratón restaura el texto al Cancelar y muestra el nuevo al Descartar`, async () => {
        await open(screen);
        const previousLabel = kind === 'race' ? race.name : kind === 'driver' ? ana.name : severity.severity;
        const nextLabel = kind === 'race' ? otherRace.name : kind === 'driver' ? bea.name : otherSeverity.severity;
        expect(displayedSelection(kind)).toBe(previousLabel);
        await edit(screen);
        await chooseOption(kind, nextLabel);
        const confirmation = expectDialog();
        if (!confirmation) return;
        expectDraft(screen);
        http.expectNone(request => request.method === 'GET');
        click('Cancelar', confirmation);
        await render();
        expect(displayedSelection(kind)).toBe(previousLabel);
        expectDraft(screen);
        http.expectNone(request => request.method === 'GET');

        await chooseOption(kind, nextLabel);
        const discard = expectDialog();
        if (!discard) return;
        click('Descartar cambios', discard);
        await render();
        const change = selection(kind);
        const request = load(screen);
        expect(request.request.params.get(change.parameter)).toBe(String((change.next as { id: number }).id));
        request.flush(screen === 'prices' ? prices : screen === 'penalties' ? [{ reason: 'Nuevo grupo' }] : []);
        await render();
        expect(displayedSelection(kind)).toBe(nextLabel);
        expect(unload().defaultPrevented).toBeFalse();
      });
    }

    for (const kind of (screen === 'penalties' ? ['race', 'driver', 'severity'] : ['race']) as Selection[]) {
      it(`${screen}: cambiar ${kind} pregunta, Cancelar conserva el borrador y restaura el control; Descartar carga la selección nueva`, async () => {
        await open(screen);
        await edit(screen);
        const change = selection(kind);
        change.control.setValue(change.next);
        await render();
        const confirmation = expectDialog();
        if (!confirmation) return;
        expectDraft(screen);
        http.expectNone(request => request.method === 'GET');
        click('Cancelar', confirmation);
        await render();
        expect(change.control.value?.id).toBe((change.previous as { id: number }).id);
        expectDraft(screen);
        http.expectNone(request => request.method === 'GET');
        change.control.setValue(change.next);
        await render();
        const discard = expectDialog();
        if (!discard) return;
        click('Descartar cambios', discard);
        await render();
        const request = load(screen);
        expect(request.request.params.get(change.parameter)).toBe(String((change.next as { id: number }).id));
        request.flush(screen === 'prices' ? { drivers: [{ ...prices.drivers[0], storedPrice: 9_000_000 }], teams: [] }
          : screen === 'penalties' ? [{ reason: 'Nuevo grupo' }] : []);
        await render();
        expect(change.control.value?.id).toBe((change.next as { id: number }).id);
        if (screen === 'prices') expect(input().value).toBe('9000000');
        else if (screen === 'penalties') expect(textarea().value).toBe('Nuevo grupo');
        else expect(positionControl().value).toBeNull();
        expect(unload().defaultPrevented).toBeFalse();
      });
    }

    it(`${screen}: datos cargados y emisiones iniciales de los hijos no son cambios`, async () => {
      await open(screen);
      expect(unload().defaultPrevented).toBeFalse();
      raceControl().setValue(otherRace);
      await render();
      expect(dialog()).toBeUndefined();
      const request = load(screen);
      expect(request.request.params.get('raceId')).toBe(String(otherRace.id));
      request.flush(screen === 'prices' ? prices : []);
      await render();
    });

    it(`${screen}: volver al valor cargado elimina los cambios y reseleccionar no descarta`, async () => {
      await open(screen);
      await edit(screen);
      raceControl().setValue({ ...race });
      await render();
      expect(dialog()).toBeUndefined();
      expectDraft(screen);
      http.expectNone(request => request.method === 'GET');
      if (screen === 'prices') type(input(), '6000000');
      else if (screen === 'penalties') type(textarea(), 'Motivo cargado');
      else positionControl().setValue(null);
      await render();
      expect(unload().defaultPrevented).toBeFalse();
      raceControl().setValue(otherRace);
      await render();
      expect(dialog()).toBeUndefined();
      load(screen).flush(screen === 'prices' ? prices : []);
    });

    it(`${screen}: guardar con éxito fija la línea base y permite cambiar sin preguntar`, async () => {
      await open(screen);
      await edit(screen);
      const request = save(screen);
      expect(request.request.headers.get('Authorization')).toBe('Bearer admin-session');
      request.flush('Guardado', { headers: { 'X-Results-Version': 'v2' } });
      if (screen === 'results' || screen === 'sprints') {
        const body = JSON.parse(String(request.request.serializeBody()));
        load(screen).flush(screen === 'sprints' ? body : body.results, { headers: { 'X-Results-Version': 'v2' } });
      }
      await render();
      expect(unload().defaultPrevented).toBeFalse();
      raceControl().setValue(otherRace);
      await render();
      expect(dialog()).toBeUndefined();
      load(screen).flush(screen === 'prices' ? prices : []);
    });

    it(`${screen}: beforeunload solo se previene mientras existan cambios`, async () => {
      await open(screen);
      expect(unload().defaultPrevented).toBeFalse();
      await edit(screen);
      expect(unload().defaultPrevented).toBeTrue();
      harness!.fixture.destroy();
      expect(unload().defaultPrevented).toBeFalse();
    });

    it(`${screen}: salir de la ruta pregunta y Cancelar conserva URL y datos`, async () => {
      await open(screen);
      await edit(screen);
      let completed = false;
      const navigation = harness!.navigateByUrl('/statute').then(() => { completed = true; });
      await render();
      const confirmation = expectDialog();
      if (!confirmation) { await navigation; return; }
      expect(completed).toBeFalse();
      expect(router.url).toBe(`/admin/${screen}`);
      expectDraft(screen);
      click('Cancelar', confirmation);
      await navigation;
      await render();
      expect(router.url).toBe(`/admin/${screen}`);
      expectDraft(screen);
      const leave = harness!.navigateByUrl('/statute');
      await render();
      const discard = expectDialog();
      if (!discard) { await leave; return; }
      click('Descartar cambios', discard);
      await leave;
      expect(router.url).toBe('/statute');
    });

    it(`${screen}: un 401 con cambios revoca la sesión y llega al login con returnUrl sin diálogo`, async () => {
      await open(screen);
      await edit(screen);
      TestBed.inject(HttpClient).put(`${environment.apiUrl}/cache/update`, {}, { context: withSession() })
        .subscribe({ error: () => {} });
      const navigation = firstValueFrom(router.events.pipe(filter(event => event instanceof NavigationEnd)));
      http.expectOne(request => request.url.endsWith('/cache/update'))
        .flush('Sesión revocada', { status: 401, statusText: 'Unauthorized' });
      await navigation;
      await render();
      expect(localStorage.getItem('auth')).toBeNull();
      expect(dialog()).toBeUndefined();
      const url = router.parseUrl(router.url);
      expect(url.root.children['primary']?.segments.map(segment => segment.path).join('/')).toBe('fantasy/login');
      expect(url.queryParams['returnUrl']).toBe(`/admin/${screen}`);
      http.match(request => request.url.endsWith('/seasons/fantasy')).forEach(request => request.flush([]));
    });
  }

  for (const screen of ['results', 'sprints', 'penalties'] as const) {
    it(`${screen}: editar durante el guardado sigue sucio tras guardar la instantánea enviada`, async () => {
      await open(screen);
      await edit(screen);
      const request = save(screen);
      if (screen === 'penalties') type(textarea(), 'Edición posterior al envío');
      else positionControl().setValue(null);
      await render();
      request.flush('Guardado', { headers: { 'X-Results-Version': 'v2' } });
      await render();
      expect(unload().defaultPrevented).toBeTrue();
      raceControl().setValue(otherRace);
      await render();
      const confirmation = expectDialog();
      if (confirmation) click('Cancelar', confirmation);
    });
  }

  for (const screen of ['results', 'sprints'] as const) {
    it(`${screen}: compara ids, ignora abandonos vacíos y compara la fecha por instante`, async () => {
      await open(screen);
      positionControl(0).setValue({ ...ana });
      const datepicker = harness!.fixture.debugElement.query(By.directive(DatePicker));
      datepicker.triggerEventHandler('ngModelChange', new Date(race.dateStart));
      click('Añadir piloto que no terminó');
      await render();
      expect(unload().defaultPrevented).toBeFalse();
      raceControl().setValue(otherRace);
      await render();
      expect(dialog()).toBeUndefined();
      load(screen).flush([]);
    });

    it(`${screen}: una carrera vacía queda limpia al reiniciarse con su fecha`, async () => {
      await open(screen, { empty: true });
      expect(unload().defaultPrevented).toBeFalse();
      raceControl().setValue(otherRace);
      await render();
      expect(dialog()).toBeUndefined();
      load(screen).flush([]);
    });

    it(`${screen}: la recarga tras borrar con éxito descarta sin otra pregunta`, async () => {
      await open(screen);
      await edit(screen);
      click(screen === 'sprints' ? 'Borrar Sprints' : 'Borrar Resultados');
      await render();
      const deletion = Array.from(document.querySelectorAll<HTMLElement>('[role="dialog"]'))
        .find(element => element.textContent?.includes('Confirmar Borrado'));
      expect(deletion).toBeDefined();
      if (!deletion) return;
      const confirm = Array.from(deletion.querySelectorAll<HTMLButtonElement>('button'))
        .find(button => button.textContent?.includes('Borrar resultados de'));
      expect(confirm).toBeDefined();
      confirm!.click();
      http.expectOne(request => request.method === 'DELETE').flush('Borrado');
      await render();
      expect(dialog()).toBeUndefined();
      load(screen).flush([], { headers: { 'X-Results-Version': 'vacio' } });
      await render();
      expect(positionControl(0).value).toBeNull();
      expect(positionControl().value).toBeNull();
      expect(unload().defaultPrevented).toBeFalse();
    });
  }

  it('penalties: Cancelar devuelve el piloto a null cuando aún no había selección', async () => {
    await open('penalties', { noDriver: true });
    await edit('penalties');
    const control = selection('driver').control;
    control.setValue(ana);
    await render();
    const confirmation = expectDialog();
    if (!confirmation) return;
    click('Cancelar', confirmation);
    await render();
    expect(control.value).toBeNull();
    expectDraft('penalties');
    http.expectNone(request => request.url.endsWith('/penalties/perDriverPerRace'));
  });

  it('penalties: seleccionar piloto con el ratón permite Cancelar a vacío y Descartar al nuevo piloto', async () => {
    await open('penalties', { noDriver: true });
    expect(displayedSelection('driver')).toBe('');
    await edit('penalties');
    await chooseOption('driver', ana.name);
    const confirmation = expectDialog();
    if (!confirmation) return;
    click('Cancelar', confirmation);
    await render();
    expect(displayedSelection('driver')).toBe('');
    expect(selection('driver').control.value).toBeNull();
    expectDraft('penalties');
    http.expectNone(request => request.method === 'GET');

    await chooseOption('driver', ana.name);
    const discard = expectDialog();
    if (!discard) return;
    click('Descartar cambios', discard);
    await render();
    const request = load('penalties');
    expect(request.request.params.get('driverId')).toBe(String(ana.id));
    request.flush([{ reason: 'Nuevo grupo' }]);
    await render();
    expect(displayedSelection('driver')).toBe(ana.name);
    expect(textarea().value).toBe('Nuevo grupo');
    expect(unload().defaultPrevented).toBeFalse();
  });

  it('penalties: Reintentar pide permiso antes de perder texto escrito tras fallar la carga', async () => {
    await open('penalties', { failed: true });
    await edit('penalties');
    click('Reintentar');
    await render();
    const confirmation = expectDialog();
    if (!confirmation) return;
    expectDraft('penalties');
    http.expectNone(request => request.method === 'GET');
    click('Cancelar', confirmation);
    await render();
    expectDraft('penalties');
    click('Reintentar');
    await render();
    const discard = expectDialog();
    if (!discard) return;
    click('Descartar cambios', discard);
    await render();
    load('penalties').flush([{ reason: 'Texto reintentado' }]);
    await render();
    expect(textarea().value).toBe('Texto reintentado');
  });

  it('prices: blur y sugerencias sin editar no son cambios sin guardar', async () => {
    await open('prices');
    root().querySelectorAll('input').forEach(element => element.dispatchEvent(new Event('blur')));
    await render();
    expect(unload().defaultPrevented).toBeFalse();
    raceControl().setValue(otherRace);
    await render();
    expect(dialog()).toBeUndefined();
    load('prices').flush(prices);
  });

  for (const failure of [false, true]) {
    it(`prices: salir de la ruta no cancela el PUT y notifica su ${failure ? 'error' : 'éxito'} al terminar`, async () => {
      await open('prices');
      // Saving the untouched suggestions is valid, and does not itself make the form dirty.
      const request = save('prices');
      await harness!.navigateByUrl('/statute');
      await render();
      expect(request.cancelled).toBeFalse();
      expect(dialog()).toBeUndefined();
      messages.calls.reset();
      if (!request.cancelled) {
        if (failure) request.flush('No se guardó GP Uno', { status: 422, statusText: 'Unprocessable Entity' });
        else request.flush('GP Uno guardado');
      }
      await render();
      expect(messages).toHaveBeenCalledWith(jasmine.objectContaining({
        severity: failure ? 'error' : 'success', detail: failure ? 'No se guardó GP Uno' : 'GP Uno guardado',
      }));
      expect(router.url).toBe('/statute');
    });
  }
});
