import { ComponentFixture, TestBed } from '@angular/core/testing';
import { signal } from '@angular/core';
import { SeasonBootstrapService } from '../../../../shared/services/season-bootstrap.service';
import { EMPTY, Observable, of, Subject, throwError } from 'rxjs';
import { provideComponentTesting } from '../../../../testing/component-test-providers';
import { FantasyApiService } from '../../../../shared/services/api/fantasy-api.service';
import { RaceApiService } from '../../../../shared/services/api/race-api.service';
import { FantasyPricesDriver } from '../../../../shared/models/fantasyPricesDriver';
import { FantasyPointsDriver } from '../../../../shared/models/fantasyPointsDriver';
import { FantasyPricesTeam } from '../../../../shared/models/fantasyPricesTeam';
import { FantasyElection } from '../../../../shared/models/fantasyElection';
import { Race } from '../../../../shared/models/race';
import { HttpErrorResponse } from '@angular/common/http';
import { MessageInfoService } from '../../../../shared/services/toastInfo.service';
import { UtilsService } from '../../../../shared/services/utils.service';
import { ERROR_PRICE_FETCH } from '../../../constants';
import { FantasyTeamComponent } from './fantasy-team.component';
import { HttpTestingController } from '@angular/common/http/testing';
import { Router } from '@angular/router';
import { AuthJWTService } from '../../../../shared/services/authJWT.service';
import { environment } from '../../../../environments/environment';

const M = 1_000_000;
const season = { id: 3, name: 'Temporada 3', number: 3 };
const race = new Race(3, 'Primera', '', '', new Date('2099-01-01T18:00:00'), season, 0);
const previous = { ...race, id: 2, name: 'Anterior', dateStart: new Date('2098-12-01T18:00:00'), finished: 1 };

const teamOf = (id: number, name: string) => ({ id, name, carImage: `${name}.avif`, logoImage: '', season });
const driver = (id: number, name: string, teamName: string, price: number, points = 10, diff = 0) => ({
  id, race, price, fantasyInfo: { totalPoints: points, differencePrice: diff },
  driver: { id, name, number: id, driverImage: `${name}.webp`, season, team: teamOf(id, teamName) }
}) as unknown as FantasyPricesDriver;
const team = (id: number, name: string, price: number, points = 10) => ({
  id, race, price, fantasyInfo: { totalPoints: points, differencePrice: 0 }, team: teamOf(id, name)
}) as unknown as FantasyPricesTeam;

describe('FantasyTeamComponent', () => {
  let fixture: ComponentFixture<FantasyTeamComponent>;
  let component: FantasyTeamComponent;
  let api: jasmine.SpyObj<FantasyApiService>;
  let actual$: Observable<Race>;
  const seasonConfirmed = signal(true);
  const drivers = [
    driver(1, 'Moraga', 'Red Bull', 20 * M, 200), driver(2, 'Juannudi', 'AlphaTauri', 10 * M, 150, 5), driver(3, 'Bubapu', 'Ferrari', 2 * M, 30, -3),
    driver(4, 'Fernando', 'Haas', 5 * M, 60), driver(5, 'Robe', 'Alpine', 3 * M, 20), driver(6, 'Caro', 'McLaren', 27 * M, 90)
  ];
  const teams = [team(1, 'Red Bull', 22 * M, 300), team(2, 'Haas', 3 * M, 40), team(3, 'Mercedes', 15 * M, 120)];
  const root = () => fixture.nativeElement as HTMLElement;
  const buttons = () => Array.from(root().querySelectorAll<HTMLButtonElement>('section[aria-labelledby="panel-title"] button'));
  const add = (name: string) => buttons().find(button => (button.getAttribute('aria-label') ?? '').startsWith('Añadir a') && button.getAttribute('aria-label')!.endsWith(name))!;
  const rowOf = (name: string) => Array.from(root().querySelectorAll('section[aria-labelledby="panel-title"] ul.grid > li')).find(li => li.textContent!.includes(name))!;
  const text = (selector: string) => root().querySelector(selector)!.textContent!.replace(/\s+/g, ' ').trim();
  const names = () => Array.from(root().querySelectorAll('section[aria-labelledby="panel-title"] ul.grid > li strong.font-display.text-lg')).map(item => item.textContent!.trim());

  function create(prices: { drivers?: FantasyPricesDriver[]; teams?: FantasyPricesTeam[] } = {}): void {
    api.getAllPricesDriver.and.returnValue(of(prices.drivers ?? drivers));
    api.getAllPricesTeam.and.returnValue(of(prices.teams ?? teams));
    fixture = TestBed.createComponent(FantasyTeamComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  }

  const ready = async () => { await fixture.whenStable(); fixture.detectChanges(); };
  const press = (button: HTMLButtonElement) => { button.click(); fixture.detectChanges(); };

  beforeEach(() => {
    seasonConfirmed.set(true);
    api = jasmine.createSpyObj('FantasyApiService', ['getDriverPrices', 'getTeamPrices', 'getDriverPoints', 'getTeamPoints', 'getAllPricesDriver', 'getAllPricesTeam', 'getFantasyElection', 'getElectionStatus', 'saveFantasyElection']);
    api.getElectionStatus.and.returnValue(of({ enabled: false }));
    api.getFantasyElection.and.returnValue(of(new FantasyElection()));
    api.saveFantasyElection.and.returnValue(of('saved'));
    actual$ = of(race);
    TestBed.configureTestingModule({
      imports: [FantasyTeamComponent],
      providers: [
        ...provideComponentTesting(),
        { provide: SeasonBootstrapService, useValue: { confirmed: seasonConfirmed } },
        { provide: FantasyApiService, useValue: api },
        { provide: RaceApiService, useValue: { getActualRace: () => actual$, getAllRacesFinishedAndActual: () => EMPTY } }
      ]
    });
  });

  afterEach(() => { fixture?.destroy(); TestBed.inject(HttpTestingController).verify(); localStorage.clear(); });

  const saveButton = () => Array.from(root().querySelectorAll('button')).find(button => button.textContent!.includes('Guardar equipo'))!;
  const fillTeam = () => {
    for (const name of ['Moraga', 'Juannudi', 'Bubapu', 'Red Bull', 'Haas']) press(add(name));
  };
  const election = (): FantasyElection => Object.assign(new FantasyElection(), {
    race, driverOne: drivers[0].driver, driverTwo: drivers[1].driver, driverThree: drivers[2].driver,
    teamOne: teams[0].team, teamTwo: teams[1].team
  });

  const accountHttp = () => TestBed.inject(HttpTestingController);
  const button = (label: string) => Array.from(document.querySelectorAll<HTMLButtonElement>('button')).find(b => b.textContent?.trim() === label)!;
  const signedIn = async (emailConfirmed: boolean | number = true) => {
    localStorage.setItem('auth', 'session-token');
    api.getElectionStatus.and.returnValue(of({ enabled: true }));
    create(); await ready();
    const request = accountHttp().expectOne(`${environment.apiUrl}/account/me`);
    expect(request.request.headers.get('Authorization')).toBe('Bearer session-token');
    if (typeof emailConfirmed === 'number') request.flush('Fallo', { status: emailConfirmed, statusText: 'Error' });
    else request.flush({ username: 'ana', emailConfirmed });
    await ready();
  };
  const openDelete = async () => { const opener = button('Eliminar mi cuenta'); opener.focus(); press(opener); await ready(); return opener; };

  it('blocks both the save control and direct saves until the season is confirmed', async () => {
    await signedIn(); fillTeam();
    seasonConfirmed.set(false);
    await ready();
    expect(saveButton().disabled).toBeTrue();
    expect(text('#save-reason')).toContain('temporada');
    component.saveTeam();
    expect(api.saveFantasyElection).not.toHaveBeenCalled();
    seasonConfirmed.set(true);
    await ready();
    expect(saveButton().disabled).toBeFalse();
  });

  it('refreshes the deadline reason and disables saving when an untouched team expires', async () => {
    jasmine.clock().install();
    try {
      jasmine.clock().mockDate(new Date('2099-01-01T04:59:00Z'));
      api.getElectionStatus.and.returnValue(of({ enabled: true }));
      create(); await ready(); fillTeam();
      const save = saveButton();
      expect(save.disabled).toBeFalse();

      jasmine.clock().mockDate(new Date('2099-01-01T05:01:00Z'));
      press(save);

      expect(api.saveFantasyElection).not.toHaveBeenCalled();
      expect(text('#save-reason')).toContain('Demasiado tarde para guardar el equipo, el plazo son 12 horas antes de la carrera');
      expect(save.disabled).toBeTrue();
    } finally {
      jasmine.clock().uninstall();
    }
  });

  it('cannot save a draft from the old season before its view is recreated', async () => {
    await signedIn(); fillTeam();
    const original = environment.seasonActual;
    try {
      environment.seasonActual = { ...original, id: original.id + 1, number: original.number + 1 };
      component.saveTeam();
      expect(api.saveFantasyElection).not.toHaveBeenCalled();
    } finally { environment.seasonActual = original; }
  });

  for (const token of ['another-session', null]) {
    it(`blocks saving and private election reads when the session changes to ${token}`, async () => {
      await signedIn(); fillTeam();
      const saveApi = TestBed.runInInjectionContext(() => new FantasyApiService());
      api.saveFantasyElection.and.callFake(election => saveApi.saveFantasyElection(election));
      const navigate = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
      const warn = spyOn(TestBed.inject(MessageInfoService), 'showWarn');
      const reads = api.getFantasyElection.calls.count();
      if (token) localStorage.setItem('auth', token);
      else localStorage.removeItem('auth');

      component.saveTeam();
      component.onRaceChange(previous as Race); await ready();
      component.retryElection();

      expect(api.saveFantasyElection).not.toHaveBeenCalled();
      accountHttp().expectNone(`${environment.apiUrl}/fantasy/saveFantasyElection`);
      expect(api.getFantasyElection.calls.count()).toBe(reads);
      expect(warn).toHaveBeenCalledOnceWith('La sesión ha cambiado en otra pestaña. Vuelve a entrar en Fantasy.');
      expect(navigate).toHaveBeenCalledOnceWith(['/fantasy']);
      expect(localStorage.getItem('auth')).toBe(token);
    });
  }

  for (const key of ['auth', null]) {
    it(`leaves the stale view on a storage event for ${key} without waiting for a click`, async () => {
      await signedIn();
      const navigate = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
      const warn = spyOn(TestBed.inject(MessageInfoService), 'showWarn');
      if (key === null) localStorage.clear();
      else localStorage.setItem('auth', 'another-session');

      window.dispatchEvent(new StorageEvent('storage', { key, storageArea: localStorage }));

      expect(warn).toHaveBeenCalledOnceWith('La sesión ha cambiado en otra pestaña. Vuelve a entrar en Fantasy.');
      expect(navigate).toHaveBeenCalledOnceWith(['/fantasy']);
    });
  }

  it('ignores unrelated storage events and auth events with the same session', async () => {
    await signedIn();
    const navigate = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
    const warn = spyOn(TestBed.inject(MessageInfoService), 'showWarn');
    window.dispatchEvent(new StorageEvent('storage', { key: 'auth', storageArea: localStorage }));
    localStorage.setItem('auth', 'another-session');
    window.dispatchEvent(new StorageEvent('storage', { key: 'device', storageArea: localStorage }));
    window.dispatchEvent(new StorageEvent('storage', { key: 'auth', storageArea: sessionStorage }));
    expect(navigate).not.toHaveBeenCalled();
    expect(warn).not.toHaveBeenCalled();
  });

  it('blocks account actions once the captured session changes', async () => {
    await signedIn(false); await openDelete(); password('clave actual');
    const navigate = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
    localStorage.setItem('auth', 'another-session');
    component.resendConfirmation();
    component.deleteAccount();
    accountHttp().expectNone(`${environment.apiUrl}/account/resendConfirmation`);
    accountHttp().expectNone(req => req.method === 'DELETE');
    expect(navigate).toHaveBeenCalledOnceWith(['/fantasy']);
    expect(localStorage.getItem('auth')).toBe('another-session');
  });

  it('does not log out a replacement session when account deletion finishes late', async () => {
    await signedIn(); await openDelete(); password('clave actual');
    component.deleteAccount();
    const request = accountHttp().expectOne(req => req.method === 'DELETE');
    const navigate = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
    localStorage.setItem('auth', 'another-session');
    request.flush('Cuenta eliminada');
    accountHttp().expectNone(`${environment.apiUrl}/account/logout`);
    expect(localStorage.getItem('auth')).toBe('another-session');
    expect(navigate).toHaveBeenCalledOnceWith(['/fantasy']);
  });

  it('reports an availability error and blocks saving without claiming Fantasy is disabled', async () => {
    const error = new Error('availability unavailable');
    const log = spyOn(console, 'error');
    api.getElectionStatus.and.returnValue(throwError(() => error));
    create(); await ready(); fillTeam();
    expect(root().textContent).not.toContain('Fantasy no habilitado');
    expect(root().querySelector('[role="status"]')?.textContent).toContain('No se pudo comprobar si Fantasy está disponible');
    expect(text('#save-reason')).toContain('No se pudo comprobar si Fantasy está disponible');
    expect(log).toHaveBeenCalledWith(error);
    expect(saveButton().disabled).toBeTrue();
    component.saveTeam();
    expect(api.saveFantasyElection).not.toHaveBeenCalled();
  });

  it('blocks saving with a truthful reason while availability is pending, then permits it on success', async () => {
    const status = new Subject<{ enabled: boolean }>();
    api.getElectionStatus.and.returnValue(status);
    create(); await ready(); fillTeam();
    expect(text('#save-reason')).toContain('Comprobando si Fantasy está disponible');
    expect(saveButton().disabled).toBeTrue();
    component.saveTeam();
    expect(api.saveFantasyElection).not.toHaveBeenCalled();
    status.next({ enabled: true }); await ready();
    expect(saveButton().disabled).toBeFalse();
    expect(text('#save-reason')).toContain('Equipo completo y válido');
  });

  it('reports the initial account error without adding a save restriction', async () => {
    const log = spyOn(console, 'error');
    await signedIn(500); fillTeam();
    expect(root().querySelector('[role="status"]')?.textContent).toContain('No se pudo comprobar si tu correo está confirmado');
    expect(log).toHaveBeenCalledWith(jasmine.objectContaining({ status: 500 }));
    expect(saveButton().disabled).toBeFalse();
    api.saveFantasyElection.and.returnValue(of('Guardado'));
    press(saveButton());
    expect(api.saveFantasyElection).toHaveBeenCalledTimes(1);
  });
  const password = (value: string) => {
    const field = document.querySelector<HTMLInputElement>('#delete-account-password')!;
    field.value = value; field.dispatchEvent(new Event('input')); fixture.detectChanges();
  };

  it('no consulta la cuenta ni ofrece borrarla sin sesión', async () => {
    create(); await ready();
    accountHttp().expectNone(`${environment.apiUrl}/account/me`);
    expect(button('Eliminar mi cuenta')).toBeUndefined();
  });

  it('bloquea el guardado con correo sin confirmar y permite reenviar una sola vez mientras espera', async () => {
    await signedIn(false); fillTeam();
    const banner = root().querySelector('[role="status"]');
    expect(banner?.textContent).toContain('Confirma tu correo para poder guardar tu equipo. Te enviamos un enlace al registrarte.');
    expect(saveButton().disabled).toBeTrue();
    component.saveTeam(); expect(api.saveFantasyElection).not.toHaveBeenCalled();
    const resend = button('Reenviar correo'); press(resend); press(resend);
    const request = accountHttp().expectOne(`${environment.apiUrl}/account/resendConfirmation`);
    expect(request.request.headers.get('Authorization')).toBe('Bearer session-token');
    expect(resend.disabled).toBeTrue();
    expect(request.request.responseType).toBe('text');
    request.flush('Se enviará el correo de confirmación');
    accountHttp().expectOne(`${environment.apiUrl}/account/me`).flush({ username: 'ana', emailConfirmed: false });
    await ready();
    expect(banner?.textContent).toContain('Se enviará el correo de confirmación');
    expect(resend.disabled).toBeFalse();
    expect(saveButton().disabled).toBeTrue();
  });

  it('muestra el texto de cuenta confirmada y oculta el aviso al refrescar la cuenta', async () => {
    await signedIn(false);
    press(button('Reenviar correo'));
    accountHttp().expectOne(`${environment.apiUrl}/account/resendConfirmation`).flush('Tu correo ya está confirmado');
    expect(component.resendMessage()).toBe('Tu correo ya está confirmado');
    accountHttp().expectOne(`${environment.apiUrl}/account/me`).flush({ username: 'ana', emailConfirmed: true });
    await ready();
    expect(root().textContent).not.toContain('Confirma tu correo para poder guardar tu equipo.');
    expect(root().querySelector('[role="status"]')?.textContent).toContain('Tu correo ya está confirmado');
    fillTeam();
    expect(saveButton().disabled).toBeFalse();
  });

  it('conserva el aviso si falla el refresco tras el reenvío', async () => {
    await signedIn(false);
    press(button('Reenviar correo'));
    accountHttp().expectOne(`${environment.apiUrl}/account/resendConfirmation`).flush('Se enviará el correo de confirmación');
    accountHttp().expectOne(`${environment.apiUrl}/account/me`).flush('Fallo', { status: 500, statusText: 'Error' });
    await ready();
    expect(root().querySelector('[role="status"]')?.textContent).toContain('Se enviará el correo de confirmación');
    expect(component.emailConfirmed()).toBeFalse();
  });

  it('muestra el mensaje del servidor en un 503 y permite reintentar', async () => {
    await signedIn(false);
    press(button('Reenviar correo'));
    const message = 'No se ha podido programar el correo. Inténtalo más tarde';
    accountHttp().expectOne(`${environment.apiUrl}/account/resendConfirmation`)
      .flush(message, { status: 503, statusText: 'Service Unavailable' });
    await ready();
    expect(root().querySelector('[role="alert"]')?.textContent).toContain(message);
    expect(button('Reenviar correo').disabled).toBeFalse();
    expect(component.emailConfirmed()).toBeFalse();
  });

  for (const status of [429, 500]) {
    it(`muestra el error de reenvío ${status} y permite reintentarlo`, async () => {
      await signedIn(false); press(button('Reenviar correo'));
      accountHttp().expectOne(`${environment.apiUrl}/account/resendConfirmation`).flush('Fallo', { status, statusText: 'Error' });
      await ready();
      expect(root().querySelector('[role="alert"]')?.textContent).toContain(status === 429 ? 'Espera unos minutos antes de pedir otro correo.' : 'No se ha podido enviar el correo. Vuelve a intentarlo.');
      expect(button('Reenviar correo').disabled).toBeFalse();
    });
  }

  for (const result of [true, 500] as const) {
    it(`permite guardar si la cuenta está confirmada o no se puede consultar (${result})`, async () => {
      await signedIn(result); fillTeam();
      expect(root().textContent).not.toContain('Confirma tu correo para poder guardar tu equipo.');
      expect(saveButton().disabled).toBeFalse();
      const error = new HttpErrorResponse({ status: 403, error: 'Confirma tu correo para jugar' });
      api.saveFantasyElection.and.returnValue(throwError(() => error));
      const toast = spyOn(TestBed.inject(MessageInfoService), 'showError');
      press(saveButton());
      expect(toast).toHaveBeenCalledOnceWith('Confirma tu correo para jugar', error);
    });
  }

  it('explica el borrado, exige contraseña y permite cancelar sin perder la sesión', async () => {
    await signedIn(); const opener = await openDelete();
    const dialog = document.querySelector('[role="dialog"]')!;
    expect(dialog.textContent).toContain('Se borrarán tu usuario, tu correo y tu contraseña. Tus elecciones dejarán de aparecer en la clasificación. No se puede deshacer.');
    expect(dialog.querySelector('label[for="delete-account-password"]')?.textContent).toBe('Contraseña actual');
    expect(document.activeElement).toBe(dialog.querySelector('#delete-account-password'));
    expect(button('Eliminar cuenta').disabled).toBeTrue();
    dialog.querySelector('form')!.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));
    accountHttp().expectNone(req => req.method === 'DELETE');
    password('clave actual'); press(button('Cancelar')); await ready();
    expect(document.querySelector('[role="dialog"]')).toBeNull();
    expect(localStorage.getItem('auth')).toBe('session-token');
    expect(document.activeElement).toBe(opener);
    await openDelete();
    expect(document.querySelector<HTMLInputElement>('#delete-account-password')?.value).toBe('');
  });

  it('borra una sola vez, cierra la sesión completa y vuelve a Fantasy', async () => {
    await signedIn();
    const auth = TestBed.inject(AuthJWTService); auth.isUserLogged = true;
    const clearSession = spyOn(auth, 'clearSession').and.callThrough();
    const toast = spyOn(TestBed.inject(MessageInfoService), 'showSuccess');
    const warn = spyOn(TestBed.inject(MessageInfoService), 'showWarn');
    const navigate = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
    await openDelete(); password('clave actual'); press(button('Eliminar cuenta')); press(button('Eliminar cuenta'));
    const request = accountHttp().expectOne(`${environment.apiUrl}/account/me`);
    expect(request.request.method).toBe('DELETE');
    expect(request.request.body).toEqual({ currentPassword: 'clave actual' });
    expect(request.request.headers.get('Authorization')).toBe('Bearer session-token');
    expect(button('Eliminar cuenta').disabled).toBeTrue();
    expect(button('Cancelar').disabled).toBeTrue();
    request.flush('Cuenta eliminada');
    accountHttp().expectNone(`${environment.apiUrl}/account/logout`);
    await ready();
    expect(document.querySelector('[role="dialog"]')).toBeNull();
    expect(clearSession).toHaveBeenCalledTimes(1);
    expect(warn).not.toHaveBeenCalled();
    expect(localStorage.getItem('auth')).toBeNull(); expect(auth.isUserLogged).toBeFalse();
    expect(toast).toHaveBeenCalledOnceWith('Cuenta eliminada');
    expect(navigate).toHaveBeenCalledOnceWith(['/fantasy']);
  });

  for (const [status, message] of [
    [400, 'La contraseña no es correcta'],
    [403, 'Las cuentas de administrador no se pueden eliminar desde aquí'],
    [429, 'Demasiados intentos, espera unos minutos'],
    [500, 'No se ha podido eliminar la cuenta. Vuelve a intentarlo.']
  ] as const) {
    it(`mantiene el diálogo y la sesión al fallar el borrado con ${status}`, async () => {
      await signedIn(); await openDelete(); password('clave incorrecta'); press(button('Eliminar cuenta'));
      accountHttp().expectOne(`${environment.apiUrl}/account/me`).flush('Fallo', { status, statusText: 'Error' });
      await ready();
      expect(document.querySelector('[role="dialog"] [role="alert"]')?.textContent).toContain(message);
      expect(button('Eliminar cuenta').disabled).toBeFalse();
      expect(localStorage.getItem('auth')).toBe('session-token');
    });
  }

  it('oculta el borrado para administradores usando el token de sesión', async () => {
    const admin = spyOn(TestBed.inject(AuthJWTService), 'checkAdmin').and.returnValue(true);
    await signedIn();
    expect(admin).toHaveBeenCalledWith('session-token');
    expect(button('Eliminar mi cuenta')).toBeUndefined();
  });

  it('fails closed while status is loading and shows the banner only after disabled is known', async () => {
    const status = new Subject<{ enabled: boolean }>();
    api.getElectionStatus.and.returnValue(status);
    create();
    await ready();
    expect(saveButton().disabled).toBeTrue();
    expect(root().textContent).not.toContain('Fantasy no habilitado para esta temporada');
    status.next({ enabled: false });
    fixture.detectChanges();
    expect(root().textContent).toContain('Fantasy no habilitado para esta temporada');
  });

  for (const status of [0, 404, 500]) {
    it(`fails closed when the status request fails with ${status}`, async () => {
      api.getElectionStatus.and.returnValue(throwError(() => new HttpErrorResponse({ status })));
      create();
      await ready();
      fillTeam();
      expect(saveButton().disabled).toBeTrue();
      expect(root().textContent).not.toContain('Fantasy no habilitado para esta temporada');
      expect(text('#save-reason')).toContain('No se pudo comprobar si Fantasy está disponible');
    });
  }

  it('saves once from the button, announces server text, and re-reads the saved election on reopening', async () => {
    api.getElectionStatus.and.returnValue(of({ enabled: true }));
    const response = new Subject<string>();
    api.saveFantasyElection.and.returnValue(response);
    const toast = spyOn(TestBed.inject(MessageInfoService), 'showSuccess');
    create();
    await ready();
    fillTeam();
    expect(saveButton().disabled).toBeFalse();
    press(saveButton());
    press(saveButton());
    expect(api.saveFantasyElection).toHaveBeenCalledOnceWith({
      race: { id: 3 }, driverOne: { id: 1 }, driverTwo: { id: 2 }, driverThree: { id: 3 },
      teamOne: { id: 1 }, teamTwo: { id: 2 }
    });
    expect(saveButton().disabled).toBeTrue();
    response.next('Equipo guardado');
    response.complete();
    await ready();
    expect(saveButton().disabled).toBeFalse();
    expect(toast).toHaveBeenCalledOnceWith('Equipo guardado');
    expect(text('[aria-live="polite"]')).toBe('Equipo guardado');
    fixture.destroy();
    api.getFantasyElection.and.returnValue(of(election()));
    create();
    await ready();
    expect(api.getFantasyElection).toHaveBeenCalledWith(3);
    expect(component.team()).toEqual({ drivers: drivers.slice(0, 3), teams: teams.slice(0, 2) });
  });

  for (const status of [400, 403, 409, 401]) {
    it(`handles a save error ${status} once and allows retry`, async () => {
      api.getElectionStatus.and.returnValue(of({ enabled: true }));
      api.saveFantasyElection.and.returnValue(throwError(() => new HttpErrorResponse({ status, error: 'Mensaje del servidor' })));
      const toast = spyOn(TestBed.inject(MessageInfoService), 'showError');
      create();
      await ready();
      fillTeam();
      press(saveButton());
      expect(api.saveFantasyElection).toHaveBeenCalledTimes(1);
      expect(saveButton().disabled).toBeFalse();
      if (status === 401) expect(toast).not.toHaveBeenCalled();
      else expect(toast).toHaveBeenCalledOnceWith('Mensaje del servidor', jasmine.any(HttpErrorResponse));
    });
  }

  for (const first of ['prices', 'election']) {
    it(`prefills by entity id when ${first} arrives first`, async () => {
      api.getElectionStatus.and.returnValue(of({ enabled: true }));
      const saved = new Subject<FantasyElection>();
      const driverPrices = new Subject<FantasyPricesDriver[]>();
      const teamPrices = new Subject<FantasyPricesTeam[]>();
      const actual = new Subject<Race>();
      actual$ = actual;
      api.getFantasyElection.and.returnValue(saved);
      create();
      api.getAllPricesDriver.and.returnValue(driverPrices);
      api.getAllPricesTeam.and.returnValue(teamPrices);
      actual.next(race);
      fixture.detectChanges();
      const pricesArrive = async () => {
        driverPrices.next(drivers.map(item => ({ ...item, id: item.id + 100 })));
        driverPrices.complete();
        teamPrices.next(teams.map(item => ({ ...item, id: item.id + 100 })));
        teamPrices.complete();
        await ready();
      };
      if (first === 'prices') await pricesArrive();
      saved.next(election());
      saved.complete();
      await ready();
      if (first === 'election') await pricesArrive();
      expect(component.team().drivers.map(item => item?.driver.id)).toEqual([1, 2, 3]);
      expect(component.team().teams.map(item => item?.team.id)).toEqual([1, 2]);
      expect(component.team().drivers[0]?.id).toBe(101);
    });
  }

  it('does not overwrite a user draft when a saved election arrives late, including a removed pick', async () => {
    api.getElectionStatus.and.returnValue(of({ enabled: true }));
    const saved = new Subject<FantasyElection>();
    api.getFantasyElection.and.returnValue(saved);
    create();
    await ready();
    press(add('Fernando'));
    component.remove({ kind: 'driver', index: 0 });
    saved.next(election());
    await ready();
    expect(component.team().drivers[0]).toBeUndefined();
    expect(component.team().drivers.filter(Boolean)).toEqual([]);
  });

  it('silently starts an empty draft when the server returns no saved election', async () => {
    api.getElectionStatus.and.returnValue(of({ enabled: true }));
    api.getFantasyElection.and.returnValue(of(null));
    const toast = spyOn(TestBed.inject(MessageInfoService), 'showError');
    create();
    await ready();
    expect(api.getFantasyElection).toHaveBeenCalledOnceWith(3);
    expect(component.missing().length).toBe(5);
    expect(toast).not.toHaveBeenCalled();
  });

  it('does not show an election error toast for an expired session', async () => {
    api.getElectionStatus.and.returnValue(of({ enabled: true }));
    api.getFantasyElection.and.returnValue(throwError(() => new HttpErrorResponse({ status: 401 })));
    const toast = spyOn(TestBed.inject(UtilsService), 'handleError').and.callThrough();
    create();
    await ready();
    expect(toast).not.toHaveBeenCalled();

    component.onRaceChange(previous as unknown as Race);
    fixture.detectChanges();
    await ready();
    expect(component.savedState()).toBe('none');
    expect(toast).not.toHaveBeenCalled();
  });

  it('loads the prices of the actual race once and starts on the first driver slot with the whole budget', async () => {
    create();
    await ready();

    expect(api.getAllPricesDriver).toHaveBeenCalledOnceWith(3);
    expect(api.getAllPricesTeam).toHaveBeenCalledOnceWith(3);
    expect(text('#panel-title')).toBe('Elegir Piloto 1');
    expect(root().querySelectorAll('section[aria-labelledby="panel-title"] ul.grid > li').length).toBe(6);
    expect(text('section[aria-labelledby="team-title"]')).toContain('$80M');
    expect(text('#save-reason')).toContain('Faltan Piloto 1, Piloto 2, Piloto 3, Equipo 1 y Equipo 2.');
    expect(root().querySelectorAll('h1').length).toBe(1);
  });

  it('keeps saving disabled with the reason while the election is not enabled', async () => {
    create();
    await ready();

    const save = Array.from(root().querySelectorAll('button')).find(button => button.textContent!.includes('Guardar equipo'))!;
    expect(save.disabled).toBeTrue();
    expect(text('#save-reason')).toContain('La elección de Fantasy no está habilitada.');
    expect(text('section[aria-labelledby="team-title"]')).not.toContain('Equipo completo y válido');
    expect(root().textContent).toContain('Fantasy no habilitado para esta temporada');
    expect(root().textContent).toContain('hasta 12 horas antes de la carrera');
  });

  it('fills the active slot, moves to the next empty one and updates the budget and the segmented bar', async () => {
    create();
    await ready();
    press(add('Moraga'));

    expect(component.remaining()).toBe(60 * M);
    expect(text('#panel-title')).toBe('Elegir Piloto 2');
    expect(root().textContent).toContain('Al fichar, pasas a Piloto 3.');
    expect(text('section[aria-labelledby="team-title"]')).toContain('$60M');
    expect(root().querySelectorAll('section[aria-labelledby="team-title"] div[aria-hidden="true"] span').length).toBe(1);
    press(add('Juannudi'));
    press(add('Bubapu'));
    expect(text('#panel-title')).toBe('Elegir Equipo 1');
    expect(root().querySelectorAll('section[aria-labelledby="panel-title"] ul.grid > li').length).toBe(3);
    expect(text('#save-reason')).toContain('Faltan Equipo 1 y Equipo 2.');
  });

  it('warns how much would be missing when a candidate fits but the team could not be completed', async () => {
    create({ teams: [team(1, 'Red Bull', 22 * M, 300), team(2, 'Mercedes', 15 * M, 120), team(3, 'Alpha', 12 * M, 40)] });
    await ready();
    press(add('Moraga'));
    press(add('Juannudi'));
    fixture.detectChanges();

    const row = rowOf('Caro');
    expect(row.textContent).toContain('Cabe, pero faltarían $4M para completar el equipo');
    const button = add('Caro');
    expect(button.disabled).toBeFalse();
    press(button);
    expect(component.remaining()).toBe(23 * M);
  });

  it('blocks a swap that does not fit and says why', async () => {
    create();
    await ready();
    press(add('Moraga'));
    press(add('Juannudi'));
    press(add('Bubapu'));
    press(add('Red Bull'));
    press(add('Mercedes'));
    component.activate({ kind: 'driver', index: 2 });
    fixture.detectChanges();

    const row = rowOf('Caro');
    expect(row.textContent).toContain('Frente a lo que tienes');
    expect(row.textContent).toContain('Te pasas $14M');
    const button = Array.from(row.querySelectorAll('button')).find(item => item.textContent!.includes('No cabe'))!;
    expect(button.disabled).toBeTrue();
    expect(button.getAttribute('aria-label')).toBe('Caro: no cabe, te pasas por $14M');
  });

  it('swaps the pick of a filled slot and shows the price and points differences', async () => {
    create();
    await ready();
    press(add('Moraga'));
    component.activate({ kind: 'driver', index: 0 });
    fixture.detectChanges();

    const row = rowOf('Juannudi');
    expect(row.textContent).toContain('precio −$10M');
    expect(row.textContent).toContain('puntos −50');
    expect(rowOf('Moraga').textContent).toContain('En tu equipo');
    press(Array.from(row.querySelectorAll('button')).find(item => item.textContent!.includes('Cambiar'))!);
    expect(component.team().drivers[0]?.driver.name).toBe('Juannudi');
    expect(component.remaining()).toBe(70 * M);
  });

  it('removes a pick and goes back to that slot', async () => {
    create();
    await ready();
    press(add('Moraga'));
    press(add('Juannudi'));
    press(root().querySelector<HTMLButtonElement>('button[aria-label="Quitar Moraga"]')!);

    expect(component.team().drivers[0]).toBeUndefined();
    expect(text('#panel-title')).toBe('Elegir Piloto 1');
    expect(component.remaining()).toBe(70 * M);
  });

  it('filters by price band and search, sorts by every column and marks the best value', async () => {
    create();
    await ready();

    expect(names()).toEqual(['Moraga', 'Juannudi', 'Caro', 'Fernando', 'Bubapu', 'Robe']);
    component.band.set('low');
    fixture.detectChanges();
    expect(names()).toEqual(['Fernando', 'Bubapu', 'Robe']);
    component.band.set('all');
    component.query.set('jua');
    fixture.detectChanges();
    expect(names()).toEqual(['Juannudi']);
    component.query.set('');
    component.sortBy('name');
    fixture.detectChanges();
    expect(names()[0]).toBe('Bubapu');
    component.sortBy('name');
    fixture.detectChanges();
    expect(names()[0]).toBe('Robe');
    component.sortBy('ppm');
    fixture.detectChanges();
    expect(names()[0]).toBe('Bubapu');
    expect(rowOf('Juannudi').querySelector('.sr-only')!.textContent).toContain('Mejor valor');
    expect(component.counts()).toEqual({ all: 6, low: 3, mid: 2, high: 1 });
    expect(component.bandOptions.map(option => option.label)).toEqual(['Todos', 'Menos de $10M', '$10M a $20M', 'Más de $20M']);
  });

  it('shows the saved team of a previous race without prices, list or remove buttons', async () => {
    const election = new FantasyElection();
    election.driverOne = drivers[0].driver;
    election.driverTwo = drivers[1].driver;
    election.driverThree = drivers[2].driver;
    election.teamOne = teams[0].team;
    election.teamTwo = teams[1].team;
    api.getFantasyElection.and.returnValue(of(election));
    create();
    await ready();
    component.onRaceChange(previous as unknown as Race);
    fixture.detectChanges();

    expect(api.getFantasyElection).toHaveBeenCalledWith(2);
    expect(root().querySelector('section[aria-labelledby="panel-title"]')).toBeNull();
    expect(root().textContent).toContain('Equipo guardado en Anterior');
    expect(root().querySelectorAll('button[aria-label^="Quitar"]').length).toBe(0);
    const saved = Array.from(root().querySelectorAll('section[aria-labelledby="slots-title"] strong')).map(item => item.textContent!.trim());
    expect(saved).toEqual(['Moraga', 'Juannudi', 'Bubapu', 'Red Bull', 'Haas']);
    expect(root().querySelector('section[aria-labelledby="slots-title"]')!.textContent).not.toContain('$');
    component.onRaceChange(race);
    fixture.detectChanges();
    expect(root().querySelector('section[aria-labelledby="panel-title"]')).not.toBeNull();
  });

  it('opens one dialog with the points and price series of a candidate and switches tabs', async () => {
    api.getDriverPoints.and.returnValue(of([{ race: { name: 'A' }, points: 10 }, { race: { name: 'B' }, points: 20 }] as unknown as FantasyPointsDriver[]));
    api.getDriverPrices.and.returnValue(of([{ race: { name: 'A' }, price: 5 * M }, { race: { name: 'B' }, price: 9 * M }] as unknown as FantasyPricesDriver[]));
    create();
    await ready();
    component.openChart(drivers[0]);
    fixture.detectChanges();

    const view = component.chart()!;
    expect(api.getDriverPoints).toHaveBeenCalledWith(1);
    expect(api.getDriverPrices).toHaveBeenCalledWith(1);
    expect(view.average).toBe(15);
    expect(view.best).toBe(20);
    expect(view.start).toBe(5 * M);
    expect(view.max).toBe(9 * M);
    expect(view.points!.labels).toEqual(['A', 'B']);
    component.chartTab('prices');
    expect(component.chart()!.tab).toBe('prices');
    component.closeChart();
    expect(component.chart()).toBeNull();
  });

  it('uses the current neutral token for an unknown team in both chart series', async () => {
    api.getDriverPoints.and.returnValue(of([{ race: { name: 'A' }, points: 10 }] as unknown as FantasyPointsDriver[]));
    api.getDriverPrices.and.returnValue(of([{ race: { name: 'A' }, price: 5 * M }] as unknown as FantasyPricesDriver[]));
    create();
    await ready();
    const root = document.documentElement;
    root.style.setProperty('--chart-neutral', '#123456');
    try {
      component.openChart(driver(99, 'Unknown driver', 'Unknown team', 5 * M));
      for (const data of [component.chart()!.points!, component.chart()!.prices!]) {
        expect(data.datasets[0].borderColor).toBe('#123456');
        expect(data.datasets[0].backgroundColor).toBe('#123456');
      }
    } finally { root.style.removeProperty('--chart-neutral'); }
  });

  it('opens the series of a team and keeps an empty chart when the series fail', async () => {
    api.getTeamPoints.and.returnValue(throwError(() => new Error('falla')));
    api.getTeamPrices.and.returnValue(of([]));
    create();
    await ready();
    component.openChart(teams[0]);

    expect(api.getTeamPoints).toHaveBeenCalledWith(1);
    expect(component.chart()!.points).toBeNull();
    expect(component.chart()!.prices).toBeNull();
  });

  it('explains when there are no prices and keeps the page usable when the price request fails', async () => {
    create({ drivers: [], teams: [] });
    await ready();
    expect(root().textContent).toContain('No hay precios para esta carrera.');
    fixture.destroy();

    api.getAllPricesDriver.and.returnValue(throwError(() => new Error(ERROR_PRICE_FETCH)));
    api.getAllPricesTeam.and.returnValue(of([]));
    fixture = TestBed.createComponent(FantasyTeamComponent);
    fixture.detectChanges();
    await ready();
    expect(root().querySelector('section[aria-labelledby="slots-title"]')).not.toBeNull();
  });
  it('is the last race when the actual race arrives after the selector and then loads the prices', async () => {
    const arrival = new Subject<Race>();
    actual$ = arrival;
    create();
    component.onRaceChange(race);
    fixture.detectChanges();

    expect(component.isLastRace()).toBeTrue();
    expect(api.getAllPricesDriver).not.toHaveBeenCalled();
    arrival.next(race);
    await ready();
    expect(api.getAllPricesDriver).toHaveBeenCalledOnceWith(3);
    expect(root().querySelector('section[aria-labelledby="panel-title"]')).not.toBeNull();
    expect(names().length).toBe(6);
  });

  it('keeps the draft team when looking at a previous race and coming back', async () => {
    create();
    await ready();
    press(add('Moraga'));
    component.onRaceChange(previous as unknown as Race);
    fixture.detectChanges();
    expect(root().querySelector('section[aria-labelledby="team-title"]')!.textContent).not.toContain('Guardar equipo');
    component.onRaceChange(race);
    fixture.detectChanges();

    expect(component.remaining()).toBe(60 * M);
    expect(text('section[aria-labelledby="team-title"]')).toContain('$60M');
  });

  it('says there is no saved team, survives a failure and ignores a late answer from another race', async () => {
    const late = new Subject<FantasyElection>();
    api.getFantasyElection.and.callFake(id => id === 2 ? late : of(new FantasyElection()));
    create();
    await ready();
    component.onRaceChange(previous as unknown as Race);
    fixture.detectChanges();
    expect(component.savedState()).toBe('loading');
    expect(root().textContent).toContain('Cargando el equipo guardado');
    component.onRaceChange({ ...previous, id: 5, name: 'Otra' } as unknown as Race);
    fixture.detectChanges();
    expect(component.savedState()).toBe('none');
    expect(root().textContent).toContain('No hay equipo guardado en Otra');
    const stale = new FantasyElection();
    stale.driverOne = drivers[0].driver;
    late.next(stale);
    fixture.detectChanges();
    expect(component.savedState()).toBe('none');

    api.getFantasyElection.and.returnValue(throwError(() => new Error('offline')));
    component.onRaceChange({ ...previous, id: 6, name: 'Rota' } as unknown as Race);
    fixture.detectChanges();
    expect(root().querySelector('[role="alert"]')?.textContent).toContain('No se ha podido cargar tu equipo de Rota.');
  });

  it('searches without caring about accents or case', async () => {
    create({ drivers: [...drivers, driver(7, 'Álvaro', 'Williams', 4 * M, 10)] });
    await ready();
    component.query.set('ALVARO');
    fixture.detectChanges();

    expect(names()).toEqual(['Álvaro']);
  });

  it('shows the chart as loading until both series arrive', async () => {
    const points = new Subject<FantasyPointsDriver[]>();
    api.getDriverPoints.and.returnValue(points);
    api.getDriverPrices.and.returnValue(of([]));
    create();
    await ready();
    component.openChart(drivers[0]);
    fixture.detectChanges();

    expect(component.chart()!.loading).toBeTrue();
    expect(document.querySelector('#chart-panel [aria-busy="true"] p-skeleton')).not.toBeNull();
    expect(document.body.textContent).toContain('Cargando gráfico');
    points.next([]);
    points.complete();
    fixture.detectChanges();
    expect(component.chart()!.loading).toBeFalse();
    component.closeChart();
    fixture.detectChanges();
    expect(component.chart()).toBeNull();
  });

  it('keeps the change panel on the last slot when the team is complete and says what it compares against', async () => {
    create();
    await ready();
    for (const name of ['Moraga', 'Juannudi', 'Bubapu', 'Red Bull', 'Haas']) press(add(name));

    expect(component.missing().length).toBe(0);
    expect(text('#panel-title')).toBe('Cambiar Equipo 2');
    expect(root().querySelector('section[aria-labelledby="panel-title"]')!.textContent).toContain('Cada fila se compara con Haas ($3M)');
    expect(root().textContent).toContain('Al cambiar, sigues en Equipo 2.');
    press(root().querySelector<HTMLButtonElement>('#slot-driver-0')!);
    expect(text('#panel-title')).toBe('Cambiar Piloto 1');
  });

  it('moves between the chart tabs with the arrow keys', async () => {
    api.getDriverPoints.and.returnValue(of([]));
    api.getDriverPrices.and.returnValue(of([]));
    create();
    await ready();
    component.openChart(drivers[0]);
    component.onTabKey(new KeyboardEvent('keydown', { key: 'ArrowRight' }), 'points');
    expect(component.chart()!.tab).toBe('prices');
    component.onTabKey(new KeyboardEvent('keydown', { key: 'Home' }), 'prices');
    expect(component.chart()!.tab).toBe('points');
    component.onTabKey(new KeyboardEvent('keydown', { key: 'a' }), 'points');
    expect(component.chart()!.tab).toBe('points');
  });

  for (const status of [0, 404, 500]) {
    it(`S35 past election ${status} shows an alert instead of an empty team and retries`, async () => {
      const toast = spyOn(TestBed.inject(MessageInfoService), 'showError');
      api.getFantasyElection.and.returnValue(throwError(() => new HttpErrorResponse({ status })));
      create(); await ready(); component.onRaceChange(previous as Race); await ready();
      expect(root().querySelector('[role="alert"]')?.textContent).toContain('No se ha podido cargar tu equipo de Anterior.');
      expect(root().textContent).not.toContain('No hay equipo guardado en Anterior');
      expect(toast).not.toHaveBeenCalled();
      const retry = Array.from(root().querySelectorAll('button')).find(b => b.textContent?.trim() === 'Reintentar');
      expect(retry).toBeDefined();
      api.getFantasyElection.and.returnValue(of(election()));
      const before = api.getFantasyElection.calls.count(); retry?.click(); await ready();
      expect(api.getFantasyElection.calls.count()).toBe(before + 1);
      expect(api.getFantasyElection).toHaveBeenCalledWith(2);
      expect(root().querySelector('[role="alert"]')).toBeNull();
      expect(root().textContent).toContain('Equipo guardado en Anterior');
    });
  }
  for (const edited of [false, true]) {
    it(`S35 draft retry ${edited ? 'preserves user edits' : 'prefills saved slots'} and clears its warning`, async () => {
      const toast = spyOn(TestBed.inject(MessageInfoService), 'showError');
      api.getElectionStatus.and.returnValue(of({ enabled: true }));
      api.getFantasyElection.and.returnValue(throwError(() => new HttpErrorResponse({ status: 503 })));
      create(); await ready();
      expect(root().querySelector('[role="alert"]')?.textContent).toContain('No se ha podido cargar tu equipo guardado. Si guardas ahora, sustituirás el anterior.');
      expect(toast).not.toHaveBeenCalled();
      if (edited) { press(add('Fernando')); }
      const pending = new Subject<FantasyElection>(); api.getFantasyElection.and.returnValue(pending);
      const retry = Array.from(root().querySelectorAll('button')).find(b => b.textContent?.trim() === 'Reintentar');
      expect(retry).toBeDefined(); const before = api.getFantasyElection.calls.count(); retry?.click(); await ready();
      expect(api.getFantasyElection.calls.count()).toBe(before + 1);
      pending.next(election()); pending.complete(); await ready();
      expect(root().querySelector('[role="alert"]')).toBeNull();
      expect(root().querySelector('section[aria-labelledby="slots-title"]')?.textContent).toContain(edited ? 'Fernando' : 'Moraga');
      if (!edited) expect(root().querySelectorAll('button[aria-label^="Quitar"]').length).toBe(5);
    });
  }
  it('S35 draft warning allows saving and does not leak into another race', async () => {
    api.getElectionStatus.and.returnValue(of({ enabled: true }));
    api.getFantasyElection.and.callFake(id => id === 3 ? throwError(() => new Error('offline')) : of(null));
    create(); await ready(); fillTeam();
    expect(root().querySelector('[role="alert"]')).not.toBeNull();
    expect(saveButton().disabled).toBeFalse();
    component.onRaceChange(previous as Race); await ready();
    expect(root().querySelector('[role="alert"]')).toBeNull();
    expect(root().textContent).toContain('No hay equipo guardado en Anterior');
  });
  it('S57 chart accessible name contains every visible points and formatted price value', async () => {
    api.getDriverPoints.and.returnValue(of([{ race: { name: 'A' }, points: 10 }, { race: { name: 'B' }, points: 20 }] as FantasyPointsDriver[]));
    api.getDriverPrices.and.returnValue(of([{ race: { name: 'A' }, price: 5 * M }, { race: { name: 'B' }, price: 9 * M }] as FantasyPricesDriver[]));
    create(); await ready(); component.openChart(drivers[0]); await ready();
    const chart = () => document.body.querySelector('[role="img"]');
    expect(chart()?.getAttribute('aria-label')).toBe('Gráfico de puntos de Moraga: A 10, B 20');
    const prices = Array.from(document.body.querySelectorAll<HTMLButtonElement>('[role="tab"]')).find(b => b.textContent?.includes('Precio'));
    expect(prices).toBeDefined(); prices?.click(); await ready();
    expect(chart()?.getAttribute('aria-label')).toBe('Gráfico de precio de Moraga: A $5M, B $9M');
  });

});
