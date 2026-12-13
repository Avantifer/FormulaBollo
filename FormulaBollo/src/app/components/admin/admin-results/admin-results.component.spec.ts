import { ComponentFixture, TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { NEVER, Observable, of, Subject, throwError, map } from 'rxjs';
import { HttpHeaders, HttpResponse } from '@angular/common/http';
import { provideComponentTesting, driverPointsFixture } from '../../../../testing/component-test-providers';
import { SelectDriversComponent } from '../../../../shared/components/select-drivers/select-drivers.component';
import { SelectRacesComponent } from '../../../../shared/components/select-races/select-races.component';
import { Driver } from '../../../../shared/models/driver';
import { Position } from '../../../../shared/models/position';
import { Race } from '../../../../shared/models/race';
import { Result } from '../../../../shared/models/result';
import { Sprint } from '../../../../shared/models/sprint';
import { DriverApiService } from '../../../../shared/services/api/driver-api.service';
import { RaceApiService } from '../../../../shared/services/api/race-api.service';
import { ResultApiService } from '../../../../shared/services/api/result-api.service';
import { SprintApiService } from '../../../../shared/services/api/sprint-api.service';
import { MessageInfoService } from '../../../../shared/services/toastInfo.service';
import { AdminResultsComponent } from './admin-results.component';

type ClosingRaceApi = RaceApiService;

function versioned<T>(request: Observable<T>): Observable<HttpResponse<T>> {
  return request.pipe(map(body => new HttpResponse({ body, headers: new HttpHeaders({ 'X-Results-Version': 'version' }) })));
}

describe('AdminResultsComponent', () => {
  let component: AdminResultsComponent;
  let fixture: ComponentFixture<AdminResultsComponent>;
  let resultApi: jasmine.SpyObj<ResultApiService>;
  let sprintApi: jasmine.SpyObj<SprintApiService>;
  let raceApi: jasmine.SpyObj<ClosingRaceApi>;
  let messages: jasmine.SpyObj<MessageInfoService>;
  let drivers: Driver[];
  let race: Race;

  beforeEach(async () => {
    drivers = [1, 2, 3, 4].map(id => ({
      ...driverPointsFixture.driver, id, name: `Piloto ${id}`, number: id,
    }));
    race = new Race(11, 'Carrera A', 'flag.png', 'circuit.png',
      '2026-05-01T10:00:00' as unknown as Date, drivers[0].season, 0);
    resultApi = jasmine.createSpyObj<ResultApiService>('ResultApiService',
      ['getAdminResults', 'deleteResultsFromRace']);
    sprintApi = jasmine.createSpyObj<SprintApiService>('SprintApiService',
      ['getAdminSprints', 'saveSprints', 'deleteSprintsFromRace']);
    raceApi = jasmine.createSpyObj<ClosingRaceApi>('RaceApiService', ['getAllRaces', 'closeRace']);
    messages = jasmine.createSpyObj<MessageInfoService>('MessageInfoService',
      ['showSuccess', 'showError', 'showWarn']);
    resultApi.getAdminResults.and.returnValue(versioned(of([])));
    sprintApi.getAdminSprints.and.returnValue(versioned(of([])));
    sprintApi.saveSprints.and.callFake(rows => {
      sprintApi.getAdminSprints.and.returnValue(versioned(of(rows)));
      return versioned(of('Sprint guardado'));
    });
    // Keep the real race selector idle until the test explicitly selects a race.
    raceApi.getAllRaces.and.returnValue(NEVER);
    raceApi.closeRace.and.callFake((_race, rows) => {
      resultApi.getAdminResults.and.returnValue(versioned(of(rows)));
      return versioned(of('Carrera cerrada'));
    });

    await TestBed.configureTestingModule({
      imports: [AdminResultsComponent],
      providers: [
        ...provideComponentTesting(),
        { provide: DriverApiService, useValue: { getAllDrivers: () => of(drivers) } },
        { provide: ResultApiService, useValue: resultApi },
        { provide: SprintApiService, useValue: sprintApi },
        { provide: RaceApiService, useValue: raceApi },
        { provide: MessageInfoService, useValue: messages },
      ],
    }).compileComponents();
    fixture = TestBed.createComponent(AdminResultsComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
    await fixture.whenStable();
    spyOn(console, 'error');
  });

  for (const sprint of [false, true]) {
    it('gives every results selector a distinct descriptive accessible name, sprint=' + sprint, async () => {
      component.isSprint = sprint;
      component.retiredDrivers = [drivers[0], drivers[1]];
      fixture.changeDetectorRef.markForCheck();
      await settle();
      const root = fixture.nativeElement as HTMLElement;
      const selectors = Array.from(root.querySelectorAll<HTMLElement>('select-races [role="combobox"], select-drivers [role="combobox"]'));
      const expected = [
        'Circuito', ...(!sprint ? ['Piloto con Vuelta Rápida', 'Piloto con la Pole'] : []),
        ...component.driversSelected.map((_, index) => 'Piloto en posición ' + (index + 1)),
        'Piloto que no terminó 1', 'Piloto que no terminó 2'
      ];
      expect(selectors.length).toBe(expected.length);
      selectors.forEach((selector, index) => {
        const labelledBy = selector.getAttribute('aria-labelledby');
        const name = labelledBy
          ? labelledBy.split(/\s+/).map(id => document.getElementById(id)?.textContent?.trim() ?? '').join(' ')
          : selector.getAttribute('aria-label');
        expect(name).withContext('selector ' + index + ', sprint=' + sprint).toBe(expected[index]);
      });
    });
  }

  it('associates the race date label with its input', () => {
    const label = fixture.nativeElement.querySelector('label[for="race-date"]');
    const input = fixture.nativeElement.querySelector('input#race-date');

    expect(label?.textContent.trim()).toBe('Fecha y Hora de la carrera');
    expect(input).not.toBeNull();
  });

  it('paints the race date as day/month/year with its time', async () => {
    component.onRaceChange({ ...race, dateStart: new Date(2025, 2, 16, 14, 30) });
    await settle();
    const input = (fixture.nativeElement as HTMLElement).querySelector<HTMLInputElement>('input#race-date')!;
    expect(input.value).toBe('16/03/2025 14:30');
  });

  afterEach(() => fixture?.destroy());

  async function settle(): Promise<void> {
    // The save sequence also uses plain RxJS promises, outside Angular's pending tasks.
    for (let turn = 0; turn < 8; turn++) await Promise.resolve();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  function complete(subject: Subject<string>, message: string): void {
    subject.next(message);
    subject.complete();
  }

  async function discardChanges(): Promise<void> {
    for (let turn = 0; turn < 8; turn++) await Promise.resolve();
    fixture.changeDetectorRef.markForCheck();
    fixture.detectChanges();
    const dialog = Array.from(document.querySelectorAll<HTMLElement>('[role="dialog"]'))
      .find(element => element.textContent?.includes('Cambios sin guardar'));
    expect(dialog).withContext('Confirmar el descarte antes de cambiar de carrera').toBeDefined();
    const discard = Array.from(dialog?.querySelectorAll('button') ?? [])
      .find(button => button.textContent?.trim() === 'Descartar cambios');
    expect(discard).toBeDefined();
    discard?.click();
    await settle();
  }

  function selectNewRace(sprint = false): void {
    component.isSprint = sprint;
    component.onRaceChange(race);
    component.onDriverChangeResult(drivers[0], 0);
    component.onDriverChangeFastLap(drivers[0]);
    component.onDriverChangePole(drivers[0]);
  }

  function saveButton(): HTMLButtonElement {
    return fixture.nativeElement.querySelector('p-button.saveResults button');
  }

  function selectLoadedRace(sprint: boolean): Result[] {
    const rows = [
      new Result(race, drivers[0], new Position(1, 1, 25), 1, 1),
      new Result(race, drivers[1], null, 0, 0),
      new Result(race, drivers[2], new Position(3, 3, 15), 0, 0),
      new Result(race, drivers[3], null, 0, 0),
    ];
    component.isSprint = sprint;
    if (sprint) sprintApi.getAdminSprints.and.returnValue(versioned(of(rows)));
    else resultApi.getAdminResults.and.returnValue(versioned(of(rows)));
    component.onRaceChange(race);
    return rows;
  }

  function savedRows(sprint: boolean): (Result | Sprint)[] {
    return (sprint ? sprintApi.saveSprints.calls.mostRecent()?.args[0]
      : raceApi.closeRace.calls.mostRecent()?.args[1]) ?? [];
  }

  function clickControl(name: string): void {
    fixture.detectChanges();
    const button: HTMLButtonElement | undefined = Array.from(
      fixture.nativeElement.querySelectorAll('button') as NodeListOf<HTMLButtonElement>,
    ).find(button => button.getAttribute('aria-label') === name || button.textContent?.trim() === name);
    expect(button).withContext(`Control accesible: ${name}`).toBeDefined();
    button?.click();
    fixture.detectChanges();
  }

  function chooseRetired(index: number, driver: Driver | null): void {
    const selectors = fixture.debugElement.queryAll(By.css('[data-testid="retired-drivers"] select-drivers'));
    expect(selectors[index]).withContext(`Selector de abandono ${index + 1}`).toBeDefined();
    selectors[index]?.componentInstance.driverChanged.emit(driver);
    fixture.detectChanges();
  }

  function participants(sprint: boolean): (number | null)[][] {
    return savedRows(sprint).map(row => [row.driver.id, row.position?.positionNumber ?? null])
      .sort((a, b) => a[0]! - b[0]!);
  }

  for (const sprint of [false, true]) {
    for (const action of ['save', 'delete']) {
      for (const fails of [false, true]) {
        it(`finishes ${action} after destroy and only toasts, sprint=${sprint}, fails=${fails}`, () => {
          selectNewRace(sprint);
          const pending = new Subject<string>();
          if (action === 'save') {
            if (sprint) sprintApi.saveSprints.and.returnValue(versioned(pending));
            else raceApi.closeRace.and.returnValue(versioned(pending));
            component.saveResults();
          } else {
            (sprint ? sprintApi.deleteSprintsFromRace : resultApi.deleteResultsFromRace).and.returnValue(pending);
            component.visible.set(true);
            component.deleteResults();
          }
          fixture.destroy();
          const saving = spyOn(component.isSaving, 'set');
          const deleting = spyOn(component.isDeleting, 'set');
          const visible = spyOn(component.visible, 'set');
          const warning = spyOn(component.reloadMessage, 'set');
          const selected = component.raceSelected;
          const dirty = component.hasUnsavedChanges();
          const reads = sprint ? sprintApi.getAdminSprints : resultApi.getAdminResults;
          reads.calls.reset();
          const error = { status: 409, error: 'Conflict' };
          if (fails) pending.error(error);
          else complete(pending, 'Terminado');
          if (fails) expect(messages.showError).toHaveBeenCalledOnceWith(error, error);
          else expect(messages.showSuccess).toHaveBeenCalledOnceWith('Terminado');
          expect(reads).not.toHaveBeenCalled();
          expect(saving).not.toHaveBeenCalled();
          expect(deleting).not.toHaveBeenCalled();
          expect(visible).not.toHaveBeenCalled();
          expect(warning).not.toHaveBeenCalled();
          expect(component.raceSelected).toBe(selected);
          expect(component.hasUnsavedChanges()).toBe(dirty);
        });
      }
    }

    it(`disables both delete dialog buttons and ignores duplicate deletes, sprint=${sprint}`, async () => {
      selectLoadedRace(sprint);
      component.visible.set(true);
      await settle();
      const pending = new Subject<string>();
      const deletion = sprint ? sprintApi.deleteSprintsFromRace : resultApi.deleteResultsFromRace;
      deletion.and.returnValue(pending);
      const buttons = Array.from(fixture.nativeElement.querySelectorAll('[role="dialog"] p-button button')) as HTMLButtonElement[];
      expect(buttons.length).toBe(2);
      buttons[1].click();
      await settle();
      expect(buttons.every(button => button.disabled)).toBeTrue();
      buttons[0].click();
      buttons[1].click();
      component.deleteResults();
      expect(deletion).toHaveBeenCalledTimes(1);
      expect(component.visible()).toBeTrue();
      pending.error(new Error('Delete failed'));
      await settle();
      expect(buttons.every(button => !button.disabled)).toBeTrue();
      component.deleteResults();
      expect(deletion).toHaveBeenCalledTimes(2);
    });

    it(`reloads stored rows after saving a new race and uses their positions on the next save, sprint=${sprint}`, async () => {
      selectNewRace(sprint);
      component.onDriverChangeResult(null, 0);
      component.onDriverChangeResult(drivers[0], 3);
      const pending = new Subject<string>();
      if (sprint) sprintApi.saveSprints.and.returnValue(versioned(pending));
      else raceApi.closeRace.and.returnValue(versioned(pending));
      component.saveResults();
      const stored = [new Result(race, drivers[0], new Position(71, 2, 18), 1, 1)];
      const reads = sprint ? sprintApi.getAdminSprints : resultApi.getAdminResults;
      reads.and.returnValue(of(new HttpResponse({ body: stored, headers: new HttpHeaders({ 'X-Results-Version': 'stored-v3' }) })));
      reads.calls.reset();
      complete(pending, 'Guardado');
      await settle();
      expect(reads).toHaveBeenCalledOnceWith(race.id);
      expect((sprint ? component.sprints() : component.results()).map(row => ({ ...row.position }))).toEqual([{ ...stored[0].position }]);
      expect(fixture.nativeElement.querySelector('p-button.deleteResults')).not.toBeNull();
      expect(component.hasUnsavedChanges()).toBeFalse();
      expect(component.driversSelected[1]?.id).toBe(drivers[0].id);
      // An existing grid keeps holes and server position ids on a subsequent save.
      component.onDriverChangeResult(drivers[1], 4);
      component.saveResults();
      expect(savedRows(sprint).map(row => [row.position?.id, row.position?.positionNumber])).toEqual([[71, 2], [5, 5]]);
      if (sprint) expect(sprintApi.saveSprints.calls.mostRecent().args[1]).toBe('stored-v3');
      else expect(raceApi.closeRace.calls.mostRecent().args[2]).toBe('stored-v3');
    });

    for (const edit of ['driver', 'date']) {
      it(`keeps ${edit} edits made during a save without reloading, sprint=${sprint}`, () => {
        selectNewRace(sprint);
        const pending = new Subject<string>();
        if (sprint) sprintApi.saveSprints.and.returnValue(versioned(pending));
        else raceApi.closeRace.and.returnValue(versioned(pending));
        component.saveResults();
        const editedDate = new Date(2026, 8, 3, 10, 15);
        if (edit === 'driver') component.onDriverChangeResult(drivers[1], 3);
        else component.raceDate = editedDate;
        const reads = sprint ? sprintApi.getAdminSprints : resultApi.getAdminResults;
        reads.calls.reset();
        complete(pending, 'Guardado');
        expect(reads).not.toHaveBeenCalled();
        expect(component.hasUnsavedChanges()).toBeTrue();
        if (edit === 'driver') expect(component.driversSelected[3]).toBe(drivers[1]);
        else expect(component.raceDate).toBe(editedDate);
      });
    }
  }

  for (const sprint of [false, true]) {
    const label = sprint ? 'sprints' : 'results';

    it(`sends only explicit participants and compacts empty slots for new ${label}`, () => {
      selectNewRace(sprint);
      component.onDriverChangeResult(drivers[1], 3);
      component.saveResults();
      expect(participants(sprint)).toEqual([[1, 1], [2, 2]]);
      expect(savedRows(sprint).every(row => !('id' in row))).toBeTrue();
    });

    it(`adds and removes explicit retired drivers for new ${label}, ignoring empty entries`, () => {
      selectNewRace(sprint);
      clickControl('Añadir piloto que no terminó');
      chooseRetired(0, drivers[1]);
      clickControl('Añadir piloto que no terminó');
      component.saveResults();
      expect(participants(sprint)).toEqual([[1, 1], [2, null]]);
      clickControl('Quitar abandono 1');
      component.saveResults();
      expect(participants(sprint)).toEqual([[1, 1]]);
      if (sprint) expect(savedRows(true).every(row => !('pole' in row) && !('fastlap' in row))).toBeTrue();
    });

    it(`renders 20 slots and edits the loaded retired list for ${label}`, () => {
      selectLoadedRace(sprint);
      fixture.detectChanges();
      expect(fixture.debugElement.queryAll(By.css('[data-testid="classified-grid"] select-drivers')).length).toBe(20);
      clickControl('Quitar abandono 1');
      clickControl('Quitar abandono 1');
      clickControl('Añadir piloto que no terminó');
      chooseRetired(0, drivers[1]);
      component.saveResults();
      expect(participants(sprint)).toEqual([[1, 1], [2, null], [3, 3]]);
    });

    it(`moves drivers between the loaded grid and retired list for ${label}`, () => {
      selectLoadedRace(sprint);
      fixture.detectChanges();
      clickControl('Vaciar posición 3');
      clickControl('Quitar abandono 1');
      component.onDriverChangeResult(drivers[1], 2);
      clickControl('Añadir piloto que no terminó');
      chooseRetired(1, drivers[2]);
      component.saveResults();
      expect(participants(sprint)).toEqual([[1, 1], [2, 3], [3, null], [4, null]]);
    });

    for (const duplicate of ['grid', 'grid-list', 'list']) {
      it(`blocks duplicate drivers in ${duplicate} for ${label}`, () => {
        selectNewRace(sprint);
        if (duplicate === 'grid') component.onDriverChangeResult({ ...drivers[0] }, 1);
        else {
          clickControl('Añadir piloto que no terminó');
          chooseRetired(0, duplicate === 'grid-list' ? { ...drivers[0] } : drivers[1]);
          if (duplicate === 'list') {
            clickControl('Añadir piloto que no terminó');
            chooseRetired(1, { ...drivers[1] });
          }
        }
        component.saveResults();
        expect(sprint ? sprintApi.saveSprints : raceApi.closeRace).not.toHaveBeenCalled();
        expectInlineWarning(/duplicado/i);
      });
    }

    it(`allows retired-only ${label} but blocks an empty submission`, () => {
      selectNewRace(sprint);
      clickControl('Vaciar posición 1');
      clickControl('Añadir piloto que no terminó');
      component.saveResults();
      expect(sprint ? sprintApi.saveSprints : raceApi.closeRace).not.toHaveBeenCalled();
      expectInlineWarning('Debes seleccionar al menos un piloto');
      chooseRetired(0, drivers[0]);
      component.saveResults();
      expect(participants(sprint)).toEqual([[1, null]]);
    });
  }

  for (const flag of ['pole', 'fastlap']) {
    it(`blocks a ${flag} driver outside the grid and list`, () => {
      selectNewRace();
      if (flag === 'pole') component.onDriverChangePole(drivers[1]);
      else component.onDriverChangeFastLap(drivers[1]);
      component.saveResults();
      expect(raceApi.closeRace).not.toHaveBeenCalled();
      expectInlineWarning(/(pole|vuelta rápida).*parrilla.*lista/i);
    });
  }

  it('keeps pole and fastlap on a retired driver, including an unchanged loaded race', () => {
    const rows = [new Result(race, drivers[0], new Position(8, 3, 15), 0, 0),
      new Result(race, drivers[1], null, 1, 1)];
    resultApi.getAdminResults.and.returnValue(versioned(of(rows)));
    component.onRaceChange(race);
    component.saveResults();
    expect((savedRows(false) as Result[]).map(row => [row.driver.id, row.position?.positionNumber ?? null, row.pole, row.fastlap]))
      .toEqual([[1, 3, 0, 0], [2, null, 1, 1]]);
    expect(savedRows(false)[0].position?.id).toBe(8);
  });

  it('preserves an unchanged loaded race with no pole or fastlap flags', () => {
    resultApi.getAdminResults.and.returnValue(versioned(of([
      new Result(race, drivers[0], new Position(8, 3, 15), 0, 0),
    ])));
    component.onRaceChange(race);
    component.saveResults();
    expectInlineWarning('Necesitas poner el piloto con la vuelta rápida');
    expectInlineWarning('Necesitas poner el piloto con la pole');
    expect(raceApi.closeRace).not.toHaveBeenCalled();
  });

  for (const flag of ['pole', 'fastlap']) {
    it(`requires ${flag} when saving a loaded race`, () => {
      resultApi.getAdminResults.and.returnValue(versioned(of([
        new Result(race, drivers[0], new Position(8, 3, 15), flag === 'fastlap' ? 0 : 1, flag === 'pole' ? 0 : 1),
      ])));
      component.onRaceChange(race);
      component.saveResults();
      expectInlineWarning(flag === 'pole'
        ? 'Necesitas poner el piloto con la pole' : 'Necesitas poner el piloto con la vuelta rápida');
      expect(raceApi.closeRace).not.toHaveBeenCalled();
    });
  }

  for (const sprint of [false, true]) {
    for (const empty of [false, true]) {
      it(`replaces edits made during loading with ${empty ? 'empty' : 'loaded'} ${sprint ? 'sprints' : 'results'}`, () => {
        component.isSprint = sprint;
        const pending = new Subject<Result[]>();
        if (sprint) sprintApi.getAdminSprints.and.returnValue(versioned(pending));
        else resultApi.getAdminResults.and.returnValue(versioned(pending));
        component.onRaceChange(race);
        const editedDate = new Date(2026, 5, 2, 14, 30);
        component.raceDate = editedDate;
        component.onDriverChangeResult(drivers[0], 0);
        component.addRetiredDriver();
        component.retiredDrivers[0] = drivers[1];
        component.addRetiredDriver();
        component.onDriverChangePole(drivers[0]);
        component.onDriverChangeFastLap(drivers[0]);

        pending.next(empty ? [] : [
          new Result(race, drivers[2], new Position(8, 3, 15), 1, 1),
          new Result(race, drivers[3], null, 0, 0),
        ]);

        const expectedGrid: (Driver | null)[] = new Array(20).fill(null);
        if (!empty) expectedGrid[2] = drivers[2];
        expect(component.driversSelected).toEqual(expectedGrid);
        expect(component.retiredDrivers).toEqual(empty ? [] : [drivers[3]]);
        expect(component.raceDate).toBe(editedDate);
        expect(component.poleDriver()).toBe(sprint ? drivers[0] : empty ? undefined : drivers[2]);
        expect(component.fastlapDriver()).toBe(sprint ? drivers[0] : empty ? undefined : drivers[2]);

        if (empty) {
          component.onDriverChangeResult(drivers[2], 2);
          component.onDriverChangePole(drivers[2]);
          component.onDriverChangeFastLap(drivers[2]);
        }
        component.saveResults();
        expect(participants(sprint)).toEqual(empty ? [[3, 1]] : [[3, 3], [4, null]]);
        expect(JSON.parse(JSON.stringify(savedRows(sprint)))[0]?.race.dateStart).toBe('2026-06-02T14:30:00');
      });
    }

    it(`discards positions from an earlier emission when loading ${sprint ? 'sprints' : 'results'}`, () => {
      component.isSprint = sprint;
      const pending = new Subject<Result[]>();
      if (sprint) sprintApi.getAdminSprints.and.returnValue(versioned(pending));
      else resultApi.getAdminResults.and.returnValue(versioned(pending));
      component.onRaceChange(race);
      pending.next([new Result(race, drivers[0], new Position(8, 3, 15), 1, 1)]);
      pending.next([]);
      component.onDriverChangeResult(drivers[1], 2);
      component.onDriverChangePole(drivers[1]);
      component.onDriverChangeFastLap(drivers[1]);
      component.saveResults();
      expect(savedRows(sprint).map(row => row.position)).toEqual([{ id: 1, positionNumber: 1, points: 0 }]);
    });
  }

  it('should create', () => expect(component).toBeTruthy());

  it('renders no native onkeydown attributes, including in the delete dialog', async () => {
    selectLoadedRace(false);
    await settle();
    const deleteButton: HTMLButtonElement = fixture.nativeElement.querySelector('p-button.deleteResults button');
    deleteButton.click();
    await settle();

    expect(fixture.nativeElement.querySelector('[role="dialog"]')).not.toBeNull();
    expect(fixture.nativeElement.querySelectorAll('[onkeydown]').length).toBe(0);
  });

  for (const sprint of [false, true]) {
    it(`shows save, conditionally shows delete and opens its dialog for ${sprint ? 'sprints' : 'results'}`, async () => {
      component.isSprint = sprint;
      await settle();
      expect(saveButton()).not.toBeNull();
      expect(fixture.nativeElement.querySelector('p-button.deleteResults')).toBeNull();
      expect(fixture.nativeElement.querySelector('[role="dialog"]')).toBeNull();

      race.season = { ...race.season, name: 'Temporada de prueba', year: '2025' };
      selectLoadedRace(sprint);
      await settle();
      const deleteButton: HTMLButtonElement = fixture.nativeElement.querySelector('p-button.deleteResults button');
      expect(deleteButton).not.toBeNull();
      expect(deleteButton.textContent).toContain(sprint ? 'Borrar Sprints' : 'Borrar Resultados');
      expect(saveButton().textContent).toContain(sprint ? 'Guardar Sprints' : 'Guardar Resultados');
      deleteButton.click();
      await settle();

      const dialog: HTMLElement = fixture.nativeElement.querySelector('[role="dialog"]');
      expect(component.visible()).toBeTrue();
      expect(dialog).not.toBeNull();
      expect(dialog.textContent).toContain('Confirmar Borrado');
      const target = `la ${sprint ? 'prueba sprint' : 'carrera'} de Carrera A (Temporada de prueba · 2025)`;
      expect(dialog.textContent).toContain(`¿Estás seguro de que quieres borrar los resultados de ${target}?`);
      const confirm = dialog.querySelector<HTMLButtonElement>('p-button.deleteResults button')!;
      expect(confirm.textContent?.trim()).toBe(`Borrar resultados de ${target}`);
    });
  }

  it('closes a race with a single snapshot request and one success message after completion', async () => {
    selectNewRace();
    const closing = new Subject<string>();
    raceApi.closeRace.and.returnValue(versioned(closing));
    component.saveResults();
    expect(raceApi.closeRace).toHaveBeenCalledTimes(1);
    expect(raceApi.closeRace.calls.mostRecent()?.args[0].finished).toBe(1);
    expect(messages.showSuccess).not.toHaveBeenCalled();
    expect(race.finished).toBe(0);
    complete(closing, 'Carrera cerrada');
    await settle();
    expect(messages.showSuccess).toHaveBeenCalledOnceWith('Carrera cerrada');
    expect((savedRows(false) as Result[]).map(row => [row.driver.id, row.position?.points ?? null, row.fastlap, row.pole]))
      .toEqual([[1, 0, 1, 1]]);
  });

  describe('saved race dates in the real selector', () => {
    let selector: SelectRacesComponent;
    let cachedRaces: Race[];
    const savedDate = '2026-06-02T14:30:00';

    beforeEach(async () => {
      cachedRaces = [race, { ...race, id: 22, name: 'Carrera B' }];
      raceApi.getAllRaces.and.returnValue(of(cachedRaces));
      resultApi.deleteResultsFromRace.and.returnValue(of('Resultados borrados'));
      selector = fixture.debugElement.query(By.directive(SelectRacesComponent)).componentInstance;
      selector.obtainAllRaces();
      await settle();
    });

    async function selectRace(id: number): Promise<void> {
      selector.racesForm.get('race')!.setValue(selector.races().find(option => option.id === id));
      await settle();
    }

    function fillGrid(): void {
      component.onDriverChangeResult(drivers[0], 0);
      component.onDriverChangeFastLap(drivers[0]);
      component.onDriverChangePole(drivers[0]);
    }

    async function saveEditedDate(): Promise<void> {
      fillGrid();
      component.raceDate = new Date(2026, 5, 2, 14, 30);
      component.saveResults();
      await settle();
    }

    it('keeps the saved date after selecting another race and back, including the next close payload', async () => {
      const onRaceChange = spyOn(component, 'onRaceChange').and.callThrough();
      const confirmDiscard = spyOn(component, 'confirmDiscard').and.callThrough();
      const loads = resultApi.getAdminResults.calls.count();
      await saveEditedDate();
      expect(component.raceSelected?.dateStart).toBe(savedDate);
      expect(selector.races().find(option => option.id === race.id)?.dateStart).toBe(savedDate);
      expect(selector.races()).not.toBe(cachedRaces);
      expect(cachedRaces[0].dateStart).toBe('2026-05-01T10:00:00');
      expect(selector.races()[1]).toBe(cachedRaces[1]);
      expect(onRaceChange).not.toHaveBeenCalled();
      expect(confirmDiscard).not.toHaveBeenCalled();
      expect(resultApi.getAdminResults.calls.count()).toBe(loads + 1);
      await selectRace(22);
      await selectRace(11);
      expect(component.raceDate).toEqual(new Date(2026, 5, 2, 14, 30));
      fillGrid();
      component.saveResults();
      expect(raceApi.closeRace).toHaveBeenCalledTimes(2);
      expect(raceApi.closeRace.calls.mostRecent().args[0].dateStart).toBe(savedDate);
    });

    it('keeps the saved date when reloading the race', async () => {
      await saveEditedDate();
      component.reloadRace();
      await settle();
      expect(component.raceDate).toEqual(new Date(2026, 5, 2, 14, 30));
    });

    it('keeps the saved date after deleting results and saving again', async () => {
      await saveEditedDate();
      component.deleteResults();
      await settle();
      expect(resultApi.deleteResultsFromRace).toHaveBeenCalledOnceWith(11);
      expect(component.raceDate).toEqual(new Date(2026, 5, 2, 14, 30));
      fillGrid();
      component.saveResults();
      expect(raceApi.closeRace).toHaveBeenCalledTimes(2);
      expect(raceApi.closeRace.calls.mostRecent().args[0].dateStart).toBe(savedDate);
    });

    it('updates the saved option even when another race is selected while closing', async () => {
      const pending = new Subject<string>();
      raceApi.closeRace.and.returnValue(versioned(pending));
      await saveEditedDate();
      selector.racesForm.get('race')!.setValue(selector.races()[1]);
      await discardChanges();
      const selected = component.raceSelected;
      const date = component.raceDate;
      complete(pending, 'Carrera cerrada');
      await settle();
      expect(component.raceSelected).toBe(selected);
      expect(component.raceDate).toBe(date);
      expect(component.hasUnsavedChanges()).toBeFalse();
      expect(selector.races()[0].dateStart).toBe(savedDate);
      expect(cachedRaces[0].dateStart).toBe('2026-05-01T10:00:00');
      await selectRace(11);
      expect(component.raceDate).toEqual(new Date(2026, 5, 2, 14, 30));
    });

    for (const status of [409, 500]) {
      it(`does not update race dates after a failed close (${status})`, async () => {
        const selected = component.raceSelected;
        raceApi.closeRace.and.returnValue(throwError(() => ({ status })));
        await saveEditedDate();
        expect(component.raceSelected).toBe(selected);
        expect(selector.races()).toBe(cachedRaces);
        expect(component.raceSelected?.dateStart).toBe('2026-05-01T10:00:00');
        expect(component.hasUnsavedChanges()).toBeTrue();
      });
    }

    it('does not update race dates after saving sprints', async () => {
      component.isSprint = true;
      await selectRace(11);
      const selected = component.raceSelected;
      await saveEditedDate();
      expect(sprintApi.saveSprints).toHaveBeenCalledTimes(1);
      expect(component.raceSelected).toEqual(selected);
      expect(selector.races()).toBe(cachedRaces);
      expect(component.raceSelected?.dateStart).toBe('2026-05-01T10:00:00');
    });
  });

  it('stops on a results save error without finishing or mutating the cached race', async () => {
    selectNewRace();
    const originalDate = race.dateStart;
    const error = new Error('No se guardaron los resultados');
    raceApi.closeRace.and.returnValue(versioned(throwError(() => error)));
    component.saveResults();
    await settle();
    expect(messages.showError).toHaveBeenCalledWith(error, error);
    expect(messages.showSuccess).not.toHaveBeenCalled();
    expect(race.finished).toBe(0);
    expect(race.dateStart).toBe(originalDate);
  });

  it('unlocks saving and keeps the form when the server cannot finish the race', async () => {
    selectNewRace();
    const error = new Error('No se pudo terminar la carrera');
    raceApi.closeRace.and.returnValue(versioned(throwError(() => error)));
    component.saveResults();
    await settle();
    expect(raceApi.closeRace).toHaveBeenCalledTimes(1);
    expect(messages.showError).toHaveBeenCalledWith(error, error);
    expect(saveButton().disabled).toBeFalse();
    expect(race.finished).toBe(0);
    expect(component.driversSelected[0]).toBe(drivers[0]);
    expect(component.fastlapDriver()).toBe(drivers[0]);
    expect(component.poleDriver()).toBe(drivers[0]);
    expect(component.raceSelected?.id).toBe(11);
  });


  it('saves a sprint without marking the race finished or running Fantasy', async () => {
    selectNewRace(true);
    component.saveResults();
    await settle();
    expect(sprintApi.saveSprints).toHaveBeenCalledTimes(1);
    expect(raceApi.closeRace).not.toHaveBeenCalled();
    expect(race.finished).toBe(0);
  });

  for (const sprint of [false, true]) {
    const label = sprint ? 'sprints' : 'results';

    it(`assigns the selected grid positions when creating ${label}`, async () => {
      selectNewRace(sprint);
      component.onDriverChangeResult(drivers[1], 1);
      component.saveResults();
      await settle();
      expect(savedRows(sprint).map(row => [row.driver.id, row.position?.positionNumber ?? null])).toEqual([
        [1, 1], [2, 2],
      ]);
    });

    it(`blocks duplicate ${label} submissions and unlocks after a save error`, async () => {
      selectNewRace(sprint);
      const pending = new Subject<string>();
      if (sprint) sprintApi.saveSprints.and.returnValue(versioned(pending));
      else raceApi.closeRace.and.returnValue(versioned(pending));
      const save = sprint ? sprintApi.saveSprints : raceApi.closeRace;
      component.saveResults();
      await settle();
      expect(saveButton().disabled).toBeTrue();
      component.saveResults();
      expect(save).toHaveBeenCalledTimes(1);
      const error = new Error('Error guardando');
      pending.error(error);
      await settle();
      expect(messages.showError).toHaveBeenCalledWith(error, error);
      expect(saveButton().disabled).toBeFalse();
      if (sprint) sprintApi.saveSprints.and.returnValue(versioned(of('Sprint guardado')));
      else raceApi.closeRace.and.returnValue(versioned(of('Carrera cerrada')));
      component.saveResults();
      await settle();
      expect(save).toHaveBeenCalledTimes(2);
    });

    it(`cancels the previous ${label} load and ignores its late response after selecting another race`, async () => {
      component.isSprint = sprint;
      const pendingA = new Subject<Result[]>();
      const pendingB = new Subject<Result[]>();
      const cancelledA = jasmine.createSpy('cancelled load A');
      const requestA = new Observable<Result[]>(subscriber => {
        const subscription = pendingA.subscribe(subscriber);
        return () => { subscription.unsubscribe(); cancelledA(); };
      });
      const raceB = { ...race, id: 22, name: 'Carrera B' };
      if (sprint) sprintApi.getAdminSprints.and.callFake(id => versioned(id === 11 ? requestA : pendingB));
      else resultApi.getAdminResults.and.callFake(id => versioned(id === 11 ? requestA : pendingB));
      component.onRaceChange(race);
      component.onRaceChange(raceB);
      expect(cancelledA).toHaveBeenCalledTimes(1);
      const rowB = new Result(raceB, drivers[1], new Position(1, 1, 25), 1, 1);
      pendingB.next([rowB]);
      pendingB.complete();
      pendingA.next([new Result(race, drivers[0], new Position(1, 1, 25), 1, 1)]);
      pendingA.complete();
      await settle();
      const rows = sprint ? component.sprints() : component.results();
      expect(component.raceSelected?.id).toBe(22);
      expect(rows.map(row => [row.race.id, row.driver.id])).toEqual([[22, 2]]);
      if (!sprint) {
        expect(component.fastlapDriver()?.id).toBe(2);
        expect(component.poleDriver()?.id).toBe(2);
      }
    });

    it(`blocks saving ${label} during a load and after a load error until a successful reload`, async () => {
      component.isSprint = sprint;
      const pending = new Subject<Result[]>();
      if (sprint) sprintApi.getAdminSprints.and.returnValue(versioned(pending));
      else resultApi.getAdminResults.and.returnValue(versioned(pending));
      component.onRaceChange(race);
      component.onDriverChangeResult(drivers[0], 0);
      component.onDriverChangeFastLap(drivers[0]);
      component.onDriverChangePole(drivers[0]);
      await settle();
      expect(saveButton().disabled).toBeTrue();
      component.saveResults();
      expect(raceApi.closeRace).not.toHaveBeenCalled();
      expect(sprintApi.saveSprints).not.toHaveBeenCalled();
      pending.error(new Error('Error cargando'));
      await settle();
      component.saveResults();
      expect(saveButton().disabled).toBeTrue();
      expect(raceApi.closeRace).not.toHaveBeenCalled();
      expect(sprintApi.saveSprints).not.toHaveBeenCalled();
      expect(messages.showError).toHaveBeenCalled();
      if (sprint) sprintApi.getAdminSprints.and.returnValue(versioned(of([])));
      else resultApi.getAdminResults.and.returnValue(versioned(of([])));
      component.onRaceChange(race);
      await discardChanges();
      component.onDriverChangeResult(drivers[0], 0);
      component.onDriverChangeFastLap(drivers[0]);
      component.onDriverChangePole(drivers[0]);
      await settle();
      expect(saveButton().disabled).toBeFalse();
      component.saveResults();
      await settle();
      expect(sprint ? sprintApi.saveSprints : raceApi.closeRace).toHaveBeenCalledTimes(1);
    });

    it(`preserves every loaded ${label} row without depending on child selector emissions`, async () => {
      selectLoadedRace(sprint);
      // Saving before rendering the child selectors exercises the parent-owned model.
      component.saveResults();
      await settle();
      expect(sprint ? sprintApi.saveSprints : raceApi.closeRace).toHaveBeenCalledTimes(1);
      expect(participants(sprint)).toEqual([
        [1, 1], [2, null], [3, 3], [4, null],
      ]);
    });

    it(`includes retired-driver selector edits in ${label} while preserving null and original positions`, async () => {
      const original = selectLoadedRace(sprint);
      await settle();
      const selectors = fixture.debugElement.queryAll(By.directive(SelectDriversComponent))
        .map(element => element.componentInstance as SelectDriversComponent);
      const offset = sprint ? 0 : 2;
      const classified = selectors.slice(offset).find(selector => selector.driverId === 3)!;
      const retired = selectors.slice(offset).find(selector => selector.driverId === 2)!;
      classified.driverChanged.emit(drivers[1]);
      retired.driverChanged.emit(drivers[2]);
      component.saveResults();
      await settle();
      expect(participants(sprint)).toEqual([
        [1, 1], [2, 3], [3, null], [4, null],
      ]);
      expect(original.map(row => [row.driver.id, row.position?.positionNumber ?? null])).toEqual([
        [1, 1], [2, null], [3, 3], [4, null],
      ]);
    });

    it(`sends the edited calendar date in ${label} without mutating the cached race`, async () => {
      selectNewRace(sprint);
      const originalDate = race.dateStart;
      component.raceDate = new Date(2026, 5, 2, 14, 30);
      component.saveResults();
      await settle();
      const payload = savedRows(sprint);
      expect(JSON.parse(JSON.stringify(payload))[0]?.race.dateStart).toBe('2026-06-02T14:30:00');
      expect(payload[0]?.race).not.toBe(race);
      expect(race.dateStart).toBe(originalDate);
      expect(race.dateStart as unknown).toBe('2026-05-01T10:00:00');
      expect(race.finished).toBe(0);
      if (!sprint) {
        const savedRace = raceApi.closeRace.calls.mostRecent()?.args[0];
        expect(JSON.parse(JSON.stringify(savedRace ?? {})).dateStart).toBe('2026-06-02T14:30:00');
        expect(savedRace).not.toBe(race);
      }
    });
  }

  it('keeps saving locked until close completes and unlocks on completion', async () => {
    selectNewRace();
    const pendingPrices = new Subject<string>();
    raceApi.closeRace.and.returnValue(versioned(pendingPrices));
    component.saveResults();
    await settle();
    expect(raceApi.closeRace).toHaveBeenCalledTimes(1);
    expect(saveButton().disabled).toBeTrue();
    component.saveResults();
    expect(raceApi.closeRace).toHaveBeenCalledTimes(1);
    complete(pendingPrices, 'Carrera cerrada');
    await settle();
    expect(saveButton().disabled).toBeFalse();
  });

  it('uses the original save snapshot when the selected race changes during submission', async () => {
    selectNewRace();
    const pendingResults = new Subject<string>();
    raceApi.closeRace.and.returnValue(versioned(pendingResults));
    component.raceDate = new Date(2026, 5, 2, 14, 30);
    component.saveResults();
    component.onRaceChange({ ...race, id: 22, name: 'Carrera B' });
    await discardChanges();
    expect(component.raceSelected?.id).toBe(22);
    component.raceDate = new Date(2026, 6, 3, 15, 0);
    complete(pendingResults, 'Carrera cerrada');
    await settle();
    expect(raceApi.closeRace.calls.mostRecent()?.args[0].id).toBe(11);
    expect(JSON.parse(JSON.stringify(raceApi.closeRace.calls.mostRecent()?.args[0] ?? {})).dateStart)
      .toBe('2026-06-02T14:30:00');
    expect(savedRows(false).every(row => row.race.id === 11)).toBeTrue();
  });

  it('clears submission errors only when switching to a different selected race', async () => {
    component.onRaceChange(race);
    await settle();
    saveButton().click();
    await settle();
    expectInlineWarning('Necesitas poner el piloto con la pole');

    component.onRaceChange({ ...race });
    await settle();
    expectInlineWarning('Necesitas poner el piloto con la pole');

    component.onRaceChange({ ...race, id: 12, name: 'Carrera B' });
    await settle();
    expect((fixture.nativeElement as HTMLElement).querySelector('[role="alert"]')).toBeNull();
    saveButton().click();
    await settle();
    expectInlineWarning('Necesitas poner el piloto con la pole');
    expect(raceApi.closeRace).not.toHaveBeenCalled();
  });

  function expectInlineWarning(message: string | RegExp): void {
    fixture.changeDetectorRef.markForCheck(); fixture.detectChanges();
    const alerts = Array.from((fixture.nativeElement as HTMLElement).querySelectorAll('[role="alert"]'));
    expect(alerts.some(alert => typeof message === 'string'
      ? alert.textContent?.includes(message) : message.test(alert.textContent ?? ''))).withContext(String(message)).toBeTrue();
    expect(messages.showWarn).not.toHaveBeenCalled();
  }
  for (const sprint of [false, true]) {
    it(`S78 ${sprint ? 'sprints' : 'results'} reports every missing field with an accessible inline description`, async () => {
      component.isSprint = sprint; component.raceDate = undefined;
      await settle(); saveButton().click(); await settle();
      const root = fixture.nativeElement as HTMLElement;
      const messagesExpected = ['Necesitas poner alguna carrera', 'Necesitas poner la fecha de la carrera'];
      if (!sprint) messagesExpected.push('Necesitas poner el piloto con la vuelta rápida', 'Necesitas poner el piloto con la pole');
      const controls = [root.querySelector('select-races [role="combobox"]'), root.querySelector('input#race-date')];
      if (!sprint) controls.push(...Array.from(root.querySelectorAll('select-drivers [role="combobox"]')).slice(0, 2));
      messagesExpected.forEach((message, index) => {
        expectInlineWarning(message);
        const control = controls[index] as HTMLElement | null;
        expect(control?.tabIndex).toBeGreaterThanOrEqual(0);
        expect(control?.getAttribute('aria-invalid')).toBe('true');
        const ids = control?.getAttribute('aria-describedby')?.split(/\s+/) ?? [];
        expect(ids.length).toBeGreaterThan(0);
        expect(ids.some(id => {
          const alert = root.querySelector('[id="' + id + '"]');
          return alert?.getAttribute('role') === 'alert' && alert.textContent?.includes(message);
        })).toBeTrue();
      });
      component.onRaceChange(race); await settle();
      expect(root.textContent).not.toContain(messagesExpected[0]);
      // Selecting a dated race legitimately supplies both race and date.
      if (!sprint) {
        expect(root.textContent).toContain(messagesExpected[2]); expect(root.textContent).toContain(messagesExpected[3]);
        component.onDriverChangeFastLap(drivers[0]); await settle();
        expect(root.textContent).not.toContain(messagesExpected[2]); expect(root.textContent).toContain(messagesExpected[3]);
        component.onDriverChangePole(drivers[0]); await settle();
        expect(root.textContent).not.toContain(messagesExpected[3]);
      }
      expect(raceApi.closeRace).not.toHaveBeenCalled(); expect(sprintApi.saveSprints).not.toHaveBeenCalled();
    });
    it(`S78 ${sprint ? 'sprints' : 'results'} places one grid alert beside save and clears it after correction`, async () => {
      selectNewRace(sprint); component.onDriverChangeResult(drivers[0], 1); await settle();
      saveButton().click(); await settle();
      const root = fixture.nativeElement as HTMLElement;
      const alerts = root.querySelectorAll('[role="alert"]');
      expect(alerts.length).toBe(1);
      expect(alerts[0]?.textContent).toContain('duplicado');
      expect(saveButton().parentElement?.parentElement?.contains(alerts[0])).toBeTrue();
      expect(messages.showWarn).not.toHaveBeenCalled();
      component.onDriverChangeResult(drivers[1], 1); await settle();
      expect(root.querySelector('[role="alert"]')).toBeNull();
    });
  }


  for (const sprint of [false, true]) {
    it(`S78 ${sprint ? 'sprints' : 'results'} clears the date error when a valid date is typed`, async () => {
      selectNewRace(sprint); component.raceDate = undefined; await settle();
      saveButton().click(); await settle(); expectInlineWarning('Necesitas poner la fecha de la carrera');
      const root = fixture.nativeElement as HTMLElement;
      const date = root.querySelector<HTMLInputElement>('input#race-date')!;
      expect(date.getAttribute('aria-invalid')).toBe('true');
      date.dispatchEvent(new KeyboardEvent('keydown', { key: '0' }));
      date.value = '02/06/2026 14:30'; date.dispatchEvent(new Event('input')); date.dispatchEvent(new Event('blur')); await settle();
      expect(date.getAttribute('aria-invalid')).not.toBe('true');
      expect(root.textContent).not.toContain('Necesitas poner la fecha de la carrera');
      expect(messages.showWarn).not.toHaveBeenCalled();
    });
  }

});
