import { HttpTestingController, TestRequest } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { Component } from '@angular/core';
import { NEVER, of } from 'rxjs';
import { Toast } from 'primeng/toast';
import { driverPointsFixture, provideComponentTesting } from '../../../../testing/component-test-providers';
import { Driver } from '../../../../shared/models/driver';
import { Race } from '../../../../shared/models/race';
import { DriverApiService } from '../../../../shared/services/api/driver-api.service';
import { RaceApiService } from '../../../../shared/services/api/race-api.service';
import { CacheService } from '../../../../shared/services/cache.service';
import { SelectDriversComponent } from '../../../../shared/components/select-drivers/select-drivers.component';
import { AdminResultsComponent } from './admin-results.component';
import { environment } from '../../../../environments/environment';

@Component({
  imports: [AdminResultsComponent, Toast],
  template: '<p-toast /><app-admin-results />',
})
class ResultsProtectionHost {}

describe('Admin results protection over HTTP and visible controls', () => {
  const VERSION = 'X-Results-Version';
  const CONFLICT = 'Otra sesión ha modificado los resultados. Recarga los datos de la carrera antes de guardar.';
  const ana: Driver = { ...driverPointsFixture.driver, id: 1, name: 'Ana' };
  const bea: Driver = { ...driverPointsFixture.driver, id: 2, name: 'Bea' };
  const race = new Race(81, 'GP Protección', '', '', '2026-05-01T12:00:00', ana.season, 0);
  const otherRace = { ...race, id: 82, name: 'Otro GP' };
  let fixture: ComponentFixture<ResultsProtectionHost>;
  let component: AdminResultsComponent;
  let http: HttpTestingController;
  let cache: CacheService;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [ResultsProtectionHost],
      providers: [
        ...provideComponentTesting(),
        { provide: DriverApiService, useValue: { getAllDrivers: () => of([ana, bea]) } },
      ],
    }).compileComponents();
    spyOn(TestBed.inject(RaceApiService), 'getAllRaces').and.returnValue(NEVER);
    spyOn(console, 'error');
    spyOn(console, 'log');
    http = TestBed.inject(HttpTestingController);
    cache = TestBed.inject(CacheService);
    cache.updateVersion(40);
    fixture = TestBed.createComponent(ResultsProtectionHost);
    fixture.detectChanges();
    component = fixture.debugElement.query(By.directive(AdminResultsComponent)).componentInstance;
    await settle();
  });

  afterEach(() => {
    fixture?.destroy();
    http.verify();
    cache.clearCache();
  });

  async function settle(): Promise<void> {
    for (let turn = 0; turn < 8; turn++) await Promise.resolve();
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  function readRequest(sprint: boolean, selected = race): TestRequest {
    return http.expectOne(request => request.method === 'GET'
      && request.url.endsWith(sprint ? '/sprints/race' : '/results/raceByPilots')
      && request.params.get('raceId') === String(selected.id));
  }

  function rows(sprint: boolean, driver = ana, selected = race) {
    return [{ race: selected, driver, position: { id: 1, positionNumber: 1, points: sprint ? 8 : 25 },
      ...(sprint ? {} : { fastlap: 1, pole: 1 }) }];
  }

  async function load(sprint: boolean, version = 'race-81-v1', selected = race, empty = false): Promise<void> {
    component.isSprint = sprint;
    component.onRaceChange(selected);
    readRequest(sprint, selected).flush(empty ? [] : rows(sprint, ana, selected), { headers: { [VERSION]: version } });
    await settle();
  }

  function saveButton(): HTMLButtonElement {
    return fixture.nativeElement.querySelector('p-button.saveResults button');
  }

  function pendingSave(sprint: boolean): TestRequest {
    return http.expectOne(request => request.method === 'PUT'
      && request.url.endsWith(sprint ? '/sprints/save' : '/races/close'));
  }

  function saveAndReload(request: TestRequest, sprint: boolean, message: string, version: string): void {
    const body = JSON.parse(String(request.request.serializeBody()));
    const stored = sprint ? body : body.results;
    request.flush(message, { headers: { [VERSION]: version } });
    // Successful unchanged submissions now reload server rows before another save.
    readRequest(sprint, component.raceSelected!).flush(stored, { headers: { [VERSION]: version } });
  }

  function reloadButton(): HTMLButtonElement | undefined {
    return Array.from(fixture.nativeElement.querySelectorAll('button') as NodeListOf<HTMLButtonElement>)
      .find(button => /recargar/i.test(button.textContent ?? button.getAttribute('aria-label') ?? ''));
  }

  async function editWinner(): Promise<void> {
    // Use the real selector's form control: exercise its output, parent binding and rendered selection.
    const selector = fixture.debugElement.query(By.css('[data-testid="classified-grid"] select-drivers'))
      .componentInstance as SelectDriversComponent;
    selector.driversForm.get('driver')!.setValue(bea);
    component.onDriverChangeFastLap(bea);
    component.onDriverChangePole(bea);
    await settle();
  }

  function winnerText(): string {
    return fixture.nativeElement.querySelector('[data-testid="classified-grid"] select-drivers')?.textContent ?? '';
  }

  function assertVersion(request: TestRequest, version: string): void {
    expect(request.request.headers.get(VERSION)).withContext('send the server token, never a cache version or a client hash').toBe(version);
  }

  for (const sprint of [false, true]) {
    const kind = sprint ? 'sprints' : 'results';

    it(`keeps edited ${kind} and the version after a server validation error`, async () => {
      await load(sprint);
      await editWinner();
      saveButton().click();
      const message = sprint ? 'El lote de sprints no es valido' : 'El lote de resultados no es valido';
      pendingSave(sprint).flush(message, { status: 400, statusText: 'Bad Request' });
      await settle();
      expect(fixture.nativeElement.querySelector('p-toast')?.textContent).toContain(message);
      expect(winnerText()).toContain('Bea');
      expect(saveButton().disabled).toBeFalse();
      expect(component.isSaving()).toBeFalse();
      saveButton().click();
      const retry = pendingSave(sprint);
      assertVersion(retry, 'race-81-v1');
      saveAndReload(retry, sprint, 'Guardado', 'race-81-v2');
    });

    it(`sends the loaded ${kind} version and shows the server success message including kept manual prices`, async () => {
      await load(sprint);
      saveButton().click();
      const request = pendingSave(sprint);
      assertVersion(request, 'race-81-v1');
      const body = JSON.parse(String(request.request.serializeBody()));
      expect(sprint ? body[0].race.id : body.race.id).toBe(81);
      const message = sprint ? 'Resultados de la sprint guardados correctamente'
        : 'Carrera cerrada correctamente. Se han conservado 3 precios manuales.';
      saveAndReload(request, sprint, message, 'race-81-v2');
      await settle();
      expect(fixture.nativeElement.querySelector('p-toast')?.textContent).toContain(message);
    });

    it(`uses the refreshed ${kind} version for a second save without reselecting the race`, async () => {
      await load(sprint);
      await editWinner();
      saveButton().click();
      saveAndReload(pendingSave(sprint), sprint, 'Guardado', 'race-81-v2');
      await settle();
      expect(saveButton().disabled).toBeFalse();
      saveButton().click();
      const second = pendingSave(sprint);
      assertVersion(second, 'race-81-v2');
      const body = JSON.parse(String(second.request.serializeBody()));
      expect((sprint ? body : body.results)[0].driver.id).toBe(2);
      saveAndReload(second, sprint, 'Guardado de nuevo', 'race-81-v2');
    });

    it(`keeps typed ${kind} after 409 and reloads only when the user chooses the visible reload action`, async () => {
      await load(sprint);
      await editWinner();
      component.raceDate = new Date(2026, 5, 2, 14, 30, 17);
      saveButton().click();
      pendingSave(sprint).flush(CONFLICT, { status: 409, statusText: 'Conflict' });
      await settle();
      expect(fixture.nativeElement.querySelector('p-toast')?.textContent).toContain(CONFLICT);
      expect(winnerText()).toContain('Bea');
      expect(component.raceDate).toEqual(new Date(2026, 5, 2, 14, 30, 17));
      http.expectNone(request => request.method === 'GET');
      const reload = reloadButton();
      expect(reload).withContext('409 must offer an explicit reload action').toBeDefined();
      if (!reload) return; // Avoid turning the missing UI assertion into a TypeError.
      reload.click();
      // Reloading also discards the edited winner and date; require the explicit choice.
      for (let turn = 0; turn < 8; turn++) await Promise.resolve();
      fixture.detectChanges();
      const dialog = Array.from(document.querySelectorAll<HTMLElement>('[role="dialog"]'))
        .find(element => element.textContent?.includes('Cambios sin guardar'));
      expect(dialog).toBeDefined();
      expect(winnerText()).toContain('Bea');
      http.expectNone(request => request.method === 'GET');
      const discard = Array.from(dialog?.querySelectorAll('button') ?? [])
        .find(button => button.textContent?.trim() === 'Descartar cambios');
      expect(discard).toBeDefined();
      discard?.click();
      for (let turn = 0; turn < 8; turn++) await Promise.resolve();
      readRequest(sprint).flush(rows(sprint), { headers: { [VERSION]: 'race-81-v2' } });
      await settle();
      expect(winnerText()).toContain('Ana');
      expect(winnerText()).not.toContain('Bea');
      saveButton().click();
      const retried = pendingSave(sprint);
      assertVersion(retried, 'race-81-v2');
      const body = JSON.parse(String(retried.request.serializeBody()));
      expect((sprint ? body : body.results)[0].driver.id).toBe(1);
      saveAndReload(retried, sprint, 'Guardado', 'race-81-v3');
    });

    it(`checks the open race after publication, warns only when its ${kind} version changes and preserves edits`, async () => {
      await load(sprint);
      await editWinner();
      cache.updateVersion(41);
      await settle();
      readRequest(sprint).flush(rows(sprint), { headers: { [VERSION]: 'race-81-v2' } });
      await settle();
      expect(winnerText()).toContain('Bea');
      const warning = fixture.nativeElement.textContent as string;
      expect(warning.toLowerCase()).toContain('recarga');
      const reload = reloadButton();
      expect(reload).toBeDefined();
      // Publication is advisory: it must neither save nor replace typed selections.
      http.expectNone(request => request.method === 'PUT' || request.method === 'DELETE');
      // If the user attempts a save, their old version must still reach the precondition.
      if (!saveButton().disabled) {
        saveButton().click();
        const request = pendingSave(sprint);
        assertVersion(request, 'race-81-v1');
        request.flush(CONFLICT, { status: 409, statusText: 'Conflict' });
      }
    });

    it(`does not warn or replace edits when a publication leaves this race's ${kind} unchanged`, async () => {
      await load(sprint);
      await editWinner();
      cache.updateVersion(41);
      await settle();
      readRequest(sprint).flush(rows(sprint), { headers: { [VERSION]: 'race-81-v1' } });
      await settle();
      expect(winnerText()).toContain('Bea');
      expect(reloadButton()).toBeUndefined();
      expect(fixture.nativeElement.querySelector('p-toast')?.textContent?.trim()).toBe('');
      saveButton().click();
      const request = pendingSave(sprint);
      assertVersion(request, 'race-81-v1');
      saveAndReload(request, sprint, 'Guardado', 'race-81-v2');
    });

    it(`does not let a late ${kind} save response replace the version of a different selected race`, async () => {
      await load(sprint);
      saveButton().click();
      const oldSave = pendingSave(sprint);
      await load(sprint, 'race-82-v1', otherRace);
      oldSave.flush('Guardado GP anterior', { headers: { [VERSION]: 'race-81-v2' } });
      await settle();
      saveButton().click();
      const request = pendingSave(sprint);
      assertVersion(request, 'race-82-v1');
      const body = JSON.parse(String(request.request.serializeBody()));
      expect(sprint ? body[0].race.id : body.race.id).toBe(82);
      saveAndReload(request, sprint, 'Guardado', 'race-82-v2');
    });

    it(`loads an empty ${kind} version and replaces it after deletion so a new save is possible`, async () => {
      await load(sprint);
      localStorage.setItem('auth', 'delete-session-token');
      const deleteTrigger = fixture.nativeElement.querySelector('p-button.deleteResults button') as HTMLButtonElement;
      deleteTrigger.click();
      await settle();
      http.expectNone(request => request.method === 'DELETE');
      const confirm = Array.from(fixture.nativeElement.querySelectorAll('button') as NodeListOf<HTMLButtonElement>)
        .find(button => button.textContent?.includes('Borrar resultados de'));
      expect(confirm).toBeDefined();
      confirm!.click();
      const deletion = http.expectOne(request => request.method === 'DELETE'
        && request.url === `${environment.apiUrl}${sprint ? '/sprints/delete' : '/results/delete'}`);
      expect(deletion.request.params.keys()).toEqual(['raceId']);
      expect(deletion.request.params.get('raceId')).toBe('81');
      expect(deletion.request.headers.get('Content-Type')).toBe('application/json');
      expect(deletion.request.headers.get('Accept')).toBe('text/plain');
      expect(deletion.request.headers.get('Authorization')).toBe('Bearer delete-session-token');
      expect(deletion.request.headers.has(VERSION)).toBeFalse();
      expect(deletion.request.body).toBeNull();
      deletion.flush('Resultados borrados correctamente', { headers: { [VERSION]: 'race-81-empty' } });
      await settle();
      expect(saveButton().disabled).toBeTrue();
      readRequest(sprint).flush([], { headers: { [VERSION]: 'race-81-empty' } });
      await settle();
      expect(component.driversSelected.every(driver => driver === null)).toBeTrue();
      expect(component.retiredDrivers).toEqual([]);
      expect(component.fastlapDriver()).toBeUndefined();
      expect(component.poleDriver()).toBeUndefined();
      await editWinner();
      saveButton().click();
      const request = pendingSave(sprint);
      assertVersion(request, 'race-81-empty');
      saveAndReload(request, sprint, 'Guardado', 'race-81-v3');
    });

    for (const changeMode of [false, true]) {
      it(`ignores a late ${kind} delete after changing ${changeMode ? 'sprint mode' : 'race'}`, async () => {
        await load(sprint);
        component.deleteResults();
        const deletion = http.expectOne(request => request.method === 'DELETE'
          && request.url.endsWith(sprint ? '/sprints/delete' : '/results/delete')
          && request.params.get('raceId') === String(race.id));
        const selected = changeMode ? race : otherRace;
        const selectedSprint = changeMode ? !sprint : sprint;
        await load(selectedSprint, 'selected-v1', selected);
        await editWinner();
        deletion.flush('Resultados borrados correctamente');
        await settle();
        http.expectNone(request => request.method === 'GET');
        expect(winnerText()).toContain('Bea');
        expect(component.raceSelected?.id).toBe(selected.id);
        saveButton().click();
        const request = pendingSave(selectedSprint);
        assertVersion(request, 'selected-v1');
        const body = JSON.parse(String(request.request.serializeBody()));
        expect((selectedSprint ? body : body.results)[0].driver.id).toBe(bea.id);
        saveAndReload(request, selectedSprint, 'Guardado', 'selected-v2');
      });
    }

    it(`preserves the form and version when deleting ${kind} fails`, async () => {
      await load(sprint);
      await editWinner();
      component.visible.set(true);
      component.deleteResults();
      http.expectOne(request => request.method === 'DELETE')
        .flush('Error al borrar', { status: 500, statusText: 'Server Error' });
      await settle();
      http.expectNone(request => request.method === 'GET');
      expect(component.visible()).toBeTrue();
      expect(winnerText()).toContain('Bea');
      saveButton().click();
      const request = pendingSave(sprint);
      assertVersion(request, 'race-81-v1');
      saveAndReload(request, sprint, 'Guardado', 'race-81-v2');
    });
  }
});
