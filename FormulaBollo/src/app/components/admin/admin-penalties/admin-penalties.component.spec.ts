import { MessageInfoService } from '../../../../shared/services/toastInfo.service';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpTestingController } from '@angular/common/http/testing';
import { driverPointsFixture, provideComponentTesting } from '../../../../testing/component-test-providers';
import { Penalty } from '../../../../shared/models/penalty';
import { Race } from '../../../../shared/models/race';
import { AdminPenaltiesComponent } from './admin-penalties.component';
import { Subject } from 'rxjs';
import { PenaltiesApiService } from '../../../../shared/services/api/penalties-api.service';

describe('AdminPenaltiesComponent', () => {
  let component: AdminPenaltiesComponent;
  let fixture: ComponentFixture<AdminPenaltiesComponent>;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [AdminPenaltiesComponent],
      providers: provideComponentTesting(),
    }).compileComponents();

    fixture = TestBed.createComponent(AdminPenaltiesComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  afterEach(() => {
    fixture?.destroy();
  });

  for (const [selector, expected] of [
    ['select-races', 'Circuito'],
    ['select-drivers', 'Piloto penalizado'],
    ['select-penalty-severities', 'Gravedad de la Penalización']
  ]) {
    it('names the penalty selector ' + selector + ' by its purpose', () => {
      const control = fixture.nativeElement.querySelector(selector + ' [role="combobox"]') as HTMLElement;
      expect(control).not.toBeNull();
      const labelledBy = control.getAttribute('aria-labelledby');
      const name = labelledBy
        ? labelledBy.split(/\s+/).map(id => document.getElementById(id)?.textContent?.trim() ?? '').join(' ')
        : control.getAttribute('aria-label');
      expect(name).toBe(expected);
    });
  }

  describe('selection load and save safety', () => {
    const driver = driverPointsFixture.driver;
    const race = new Race(11, 'Carrera A', '', '', new Date('2026-05-01'), driver.season, 1);
    const severity = { id: 3, severity: 'Grave' };
    let http: HttpTestingController;

    const isLoad = (request: { url: string }) => request.url.endsWith('/penalties/perDriverPerRace');
    const isSave = (request: { url: string; method: string }) =>
      request.method === 'PUT' && request.url.endsWith('/penalties/save');
    const saveButton = () => fixture.nativeElement.querySelector('p-button.savePenalties button') as HTMLButtonElement;
    const textarea = () => fixture.nativeElement.querySelector('textarea') as HTMLTextAreaElement;
    const stored = () => new Penalty(1, race, driver, 'Motivo existente.', severity, driver.season);
    const dialog = () => fixture.nativeElement.querySelector('[role="dialog"]') as HTMLElement | null;
    const dialogButton = (label: string) => Array.from(dialog()!.querySelectorAll('button'))
      .find(button => button.textContent?.trim() === label)!;

    async function waitForDialogToClose(): Promise<void> {
      if (!dialog()) return;
      await new Promise<void>(resolve => {
        const observer = new MutationObserver(() => {
          if (!dialog()) {
            observer.disconnect();
            resolve();
          }
        });
        observer.observe(fixture.nativeElement, { childList: true, subtree: true });
      });
    }

    function selectGroup(): void {
      component.onRaceChange(race);
      component.onDriverChange(driver);
      component.onPenaltySeverityChange(severity);
    }

    async function render(): Promise<void> {
      fixture.changeDetectorRef.markForCheck();
      fixture.detectChanges();
      await fixture.whenStable();
      fixture.detectChanges();
    }

    beforeEach(() => {
      http = TestBed.inject(HttpTestingController);
      http.expectOne(request => request.url.endsWith('/penalties/totalPerDriver')).flush([]);
      spyOn(console, 'error');
    });

    for (const empty of [false, true]) {
      for (const fails of [false, true]) {
        it(`finishes a ${empty ? 'delete' : 'save'} after destroy, fails=${fails}`, () => {
          const messages = TestBed.inject(MessageInfoService);
          const success = spyOn(messages, 'showSuccess');
          const failure = spyOn(messages, 'showError');
          selectGroup();
          http.expectOne(isLoad).flush([stored()]);
          if (empty) component.penaltiesToShow.set('');
          component.savePenalties();
          if (empty) component.confirmDeletePenalties();
          const request = http.expectOne(isSave);
          fixture.destroy();
          const saving = spyOn(component.isSaving, 'set');
          const count = spyOn(component.loadedPenaltyCount, 'set');
          const dialog = spyOn(component.deleteConfirmationVisible, 'set');
          const reload = spyOn(component, 'reloadPenaltiesTable');
          expect(request.cancelled).toBeFalse();
          if (!request.cancelled) {
            if (fails) request.flush('Failed', { status: 500, statusText: 'Error' });
            else request.flush('Terminado');
          }
          if (fails) expect(failure).toHaveBeenCalledTimes(1);
          else expect(success).toHaveBeenCalledOnceWith('Terminado');
          expect(saving).not.toHaveBeenCalled();
          expect(count).not.toHaveBeenCalled();
          expect(dialog).not.toHaveBeenCalled();
          expect(reload).not.toHaveBeenCalled();
        });
      }
    }

    for (const season of [driver.season, undefined]) {
      it(`sends the selected race season, falling back only when absent: ${season?.number}`, () => {
        component.raceSelected = { ...race, season: season! };
        component.driverSelected = driver;
        component.penaltySeveritySelected = severity;
        component.penaltiesToShow.set('Motivo');
        component.cleanPenalties();
        expect(component.penaltiesToSave[0].season).toEqual(season ?? component.actualSeason);
      });
    }

    for (const action of ['Cancelar', 'Borrar']) {
      it(`asks before clearing a loaded group and handles ${action}`, async () => {
        selectGroup();
        http.expectOne(isLoad).flush([stored(), { ...stored(), id: 2 }]);
        await render();
        textarea().value = '';
        textarea().dispatchEvent(new Event('input', { bubbles: true }));
        await render();
        saveButton().click();
        await render();

        http.expectNone(isSave);
        expect(dialog()).not.toBeNull();
        expect(dialog()?.textContent).toContain('Vas a borrar 2 penalizaciones de este grupo. Esta acción no se puede deshacer.');
        dialogButton(action).click();
        await render();
        if (action === 'Cancelar') {
          http.expectNone(isSave);
          await waitForDialogToClose();
          expect(dialog()).toBeNull();
          expect(textarea().value).toBe('');
        } else {
          const save = http.expectOne(isSave);
          expect(save.request.body).toEqual([]);
          expect(save.request.params.get('driverId')).toBe(String(driver.id));
          expect(save.request.params.get('raceId')).toBe(String(race.id));
          expect(save.request.params.get('severityId')).toBe(String(severity.id));
          expect(dialogButton('Borrar').disabled).toBeTrue();
          dialogButton('Borrar').click();
          component.savePenalties();
          http.expectNone(isSave);
          save.flush('Guardado');
          await render();
          await waitForDialogToClose();
          expect(dialog()).toBeNull();
          saveButton().click();
          http.expectOne(isSave).flush('Guardado');
        }
      });
    }

    it('saves an already empty group without confirmation', async () => {
      selectGroup();
      http.expectOne(isLoad).flush([]);
      await render();
      saveButton().click();
      const save = http.expectOne(isSave);
      expect(save.request.body).toEqual([]);
      await render();
      expect(dialog()).toBeNull();
      save.flush('Guardado');
    });

    it('blocks saving until the current selection load succeeds', async () => {
      selectGroup();
      const load = http.expectOne(isLoad);
      await render();

      expect(saveButton().disabled).toBeTrue();
      saveButton().click();
      component.savePenalties();
      http.expectNone(isSave);

      load.flush([]);
      await render();
      expect(saveButton().disabled).toBeFalse();
    });

    it('preserves decimals and abbreviations in one penalty per line', async () => {
      selectGroup();
      http.expectOne(isLoad).flush([stored()]);
      await render();
      textarea().value = '  Exceso en pit lane (60.5 km/h).\r\nart. 4.2 del reglamento.  ';
      textarea().dispatchEvent(new Event('input', { bubbles: true }));
      await render();
      saveButton().click();

      const save = http.expectOne(isSave);
      expect(save.request.params.get('driverId')).toBe(String(driver.id));
      expect(save.request.params.get('raceId')).toBe('11');
      expect(save.request.params.get('severityId')).toBe('3');
      expect(save.request.body).toEqual([
        new Penalty(0, race, driver, 'Exceso en pit lane (60.5 km/h).', severity, race.season),
        new Penalty(0, race, driver, 'art. 4.2 del reglamento.', severity, race.season),
      ]);
      save.flush('Guardado');
    });

    it('loads one penalty per line and saves the same reasons without editing', async () => {
      const reasons = ['Exceso en pit lane (60.5 km/h).', 'art. 4.2 del reglamento.'];
      selectGroup();
      http.expectOne(isLoad).flush(reasons.map((reason, index) => ({ ...stored(), id: index + 1, reason })));
      await render();
      expect(textarea().value).toBe(reasons.join('\n'));
      saveButton().click();
      const save = http.expectOne(isSave);
      expect(save.request.body.map((penalty: Penalty) => penalty.reason)).toEqual(reasons);
      save.flush('Guardado');
    });

    it('ignores blank lines and preserves text with and without a final period', async () => {
      selectGroup();
      http.expectOne(isLoad).flush([]);
      await render();
      textarea().value = '\n  \n  Sin punto final  \n\n Con punto. \n \n';
      textarea().dispatchEvent(new Event('input', { bubbles: true }));
      await render();
      saveButton().click();
      const save = http.expectOne(isSave);
      expect(save.request.body.map((penalty: Penalty) => penalty.reason)).toEqual(['Sin punto final', 'Con punto.']);
      save.flush('Guardado');
    });

    it('sends no save request after a failed load, even for an empty textarea', async () => {
      selectGroup();
      http.expectOne(isLoad).flush('Load failed', { status: 500, statusText: 'Server Error' });
      await render();

      expect(textarea().value).toBe('');
      expect(saveButton().disabled).toBeTrue();
      saveButton().click();
      component.savePenalties();
      http.expectNone(isSave);
    });

    it('offers Reintentar after a failed load and enables saving only after retry succeeds', async () => {
      selectGroup();
      http.expectOne(isLoad).flush('Load failed', { status: 500, statusText: 'Server Error' });
      await render();

      const retry = Array.from(fixture.nativeElement.querySelectorAll('button') as NodeListOf<HTMLButtonElement>)
        .find(button => button.textContent?.includes('Reintentar'));
      expect(retry).withContext('A failed load needs a visible retry control').toBeDefined();
      if (!retry) return;
      retry.click();
      const load = http.expectOne(isLoad);
      expect(load.request.params.get('driverId')).toBe(String(driver.id));
      expect(load.request.params.get('raceId')).toBe(String(race.id));
      expect(load.request.params.get('severityId')).toBe(String(severity.id));
      await render();
      expect(saveButton().disabled).toBeTrue();
      component.savePenalties();
      http.expectNone(isSave);

      load.flush([stored()]);
      await render();
      expect(textarea().value).toBe('Motivo existente.');
      expect(saveButton().disabled).toBeFalse();
      saveButton().click();
      const save = http.expectOne(isSave);
      expect(save.request.body.map((penalty: Penalty) => penalty.reason)).toEqual(['Motivo existente.']);
      save.flush('Guardado');
    });

    for (const selection of ['driver', 'race', 'severity'] as const) {
      function changeSelection(): void {
        if (selection === 'driver') component.onDriverChange({ ...driver, id: 2 });
        if (selection === 'race') component.onRaceChange({ ...race, id: 12 });
        if (selection === 'severity') component.onPenaltySeverityChange({ id: 4, severity: 'Leve' });
      }

      it(`clears the textarea and blocks saving while a new ${selection} selection loads`, async () => {
        selectGroup();
        http.expectOne(isLoad).flush([stored()]);
        await render();
        expect(textarea().value).toBe('Motivo existente.');
        expect(saveButton().disabled).toBeFalse();

        changeSelection();
        const load = http.expectOne(isLoad);
        await render();
        expect(textarea().value).toBe('');
        expect(saveButton().disabled).toBeTrue();
        component.savePenalties();
        http.expectNone(isSave);

        load.flush('Load failed', { status: 500, statusText: 'Server Error' });
        await render();
        expect(saveButton().disabled).toBeTrue();
        component.savePenalties();
        http.expectNone(isSave);
      });

      it(`ignores an older ${selection} response arriving last and saves only the current selection`, async () => {
        // Subjects let the obsolete response arrive even when switchMap has unsubscribed from it.
        const older = new Subject<Penalty[]>();
        const current = new Subject<Penalty[]>();
        spyOn(TestBed.inject(PenaltiesApiService), 'getPenaltiesPerDriverAndPerRace')
          .and.returnValues(older, current);
        selectGroup();
        changeSelection();
        const currentPenalty = new Penalty(2, component.raceSelected!, component.driverSelected!,
          'Motivo actual.', component.penaltySeveritySelected!, driver.season);
        current.next([currentPenalty]);
        current.complete();
        older.next([stored()]);
        older.complete();
        await render();

        expect(textarea().value).toBe('Motivo actual.');
        saveButton().click();
        const save = http.expectOne(isSave);
        expect(save.request.params.get('driverId')).toBe(selection === 'driver' ? '2' : String(driver.id));
        expect(save.request.params.get('raceId')).toBe(selection === 'race' ? '12' : String(race.id));
        expect(save.request.params.get('severityId')).toBe(selection === 'severity' ? '4' : String(severity.id));
        expect(save.request.body).toEqual([
          jasmine.objectContaining({ ...currentPenalty, id: 0, season: component.raceSelected!.season }),
        ]);
        save.flush('Guardado');
      });
    }

    for (const outcome of ['success', 'failure'] as const) {
      it(`disables saving and ignores a second submission until the pending save ends in ${outcome}`, async () => {
        selectGroup();
        http.expectOne(isLoad).flush([stored()]);
        await render();
        saveButton().click();
        const save = http.expectOne(isSave);
        await render();

        expect(saveButton().disabled).toBeTrue();
        saveButton().click();
        component.savePenalties();
        http.expectNone(isSave);

        if (outcome === 'success') save.flush('Guardado');
        else save.flush('Save failed', { status: 500, statusText: 'Server Error' });
        await render();
        expect(saveButton().disabled).toBeFalse();
        saveButton().click();
        http.expectOne(isSave).flush('Guardado');
      });
    }

    it('keeps the penalty reason editable after a server season validation error', async () => {
      const messages = spyOn(TestBed.inject(MessageInfoService), 'showError').and.callThrough();
      selectGroup();
      http.expectOne(isLoad).flush([stored()]);
      component.penaltiesToShow.set('Motivo corregido.');
      await render();
      saveButton().click();
      http.expectOne(isSave).flush('La temporada no coincide con la carrera',
        { status: 400, statusText: 'Bad Request' });
      await render();
      expect(messages).toHaveBeenCalled();
      expect(textarea().value).toBe('Motivo corregido.');
      expect(component.isSaving()).toBeFalse();
      expect(saveButton().disabled).toBeFalse();
      saveButton().click();
      http.expectOne(isSave).flush('Guardado');
    });
  });

  it('should create', () => {
    expect(component).toBeTruthy();
  });

  it('sends the selected severityId when saving empty penalties', () => {
    const http = TestBed.inject(HttpTestingController);
    const driver = driverPointsFixture.driver;
    const race = new Race(11, 'Carrera A', '', '', new Date('2026-05-01'), driver.season, 1);
    const severity = { id: 3, severity: 'Grave' };
    http.expectOne(request => request.url.endsWith('/penalties/totalPerDriver')).flush([]);

    component.onRaceChange(race);
    component.onDriverChange(driver);
    component.onPenaltySeverityChange(severity);
    http.expectOne(request => request.url.endsWith('/penalties/perDriverPerRace'))
      .flush([]);
    expect(component.penaltiesToShow()).toBe('');

    component.penaltiesToShow.set('');
    component.savePenalties();

    const save = http.expectOne(request => request.method === 'PUT' && request.url.endsWith('/penalties/save'));
    expect(save.request.body).toEqual([]);
    expect(save.request.params.get('driverId')).toBe(String(driver.id));
    expect(save.request.params.get('raceId')).toBe(String(race.id));
    expect(save.request.params.get('severityId')).toBe(String(severity.id));
    save.flush('Penalizaciones eliminadas correctamente');
  });

  it('renders loaded penalties in a timing tower with team borders and severity chips', async () => {
    const driver = driverPointsFixture.driver;
    const race = new Race(11, 'Carrera A', '', '', new Date('2026-05-01'), driver.season, 1);
    const severities = ['Aviso', 'Leve', 'Grave'];
    const colors = ['text-ink-soft', 'text-warn', 'text-sector-down'];
    const penalties = severities.map((severity, index) =>
      new Penalty(index + 1, race, driver, `Motivo ${index + 1}`, { id: index + 1, severity }, driver.season));
    TestBed.inject(HttpTestingController)
      .expectOne(request => request.url.endsWith('/penalties/totalPerDriver')).flush(penalties);
    await fixture.whenStable();
    fixture.detectChanges();

    const tower: HTMLElement = fixture.nativeElement.querySelector('p-table.penaltiesTable.timing-tower');
    expect(tower).not.toBeNull();
    const rows = tower.querySelectorAll('tbody tr');
    expect(rows.length).toBe(3);
    rows.forEach((row, index) => {
      const cells = row.querySelectorAll('td');
      expect(cells[0].classList).toContain('border-Ferrari');
      expect(cells[0].textContent).toContain(driver.name);
      expect(cells[1].textContent).toContain(race.name);
      const chip = cells[2].querySelector('span')!;
      expect(chip.textContent!.trim()).toBe(severities[index]);
      for (const className of ['bg-panel-alt', 'border', 'border-rule', colors[index]]) {
        expect(chip.classList).toContain(className);
      }
      expect(cells[3].textContent).toContain(penalties[index].reason);
    });
  });

  it('S56 associates the penalty reason label with the textarea', () => {
    const root = fixture.nativeElement as HTMLElement;
    const label = root.querySelector<HTMLLabelElement>('label[for="penalty-reason"]');
    expect(label?.textContent?.trim()).toBe('Razón de la penalización');
    expect(label?.control).toBe(root.querySelector('textarea'));
    expect(root.querySelector('textarea')?.id).toBe('penalty-reason');
  });
  it('S55 uses neutral league color for the information button and dialog icon', async () => {
    const root = fixture.nativeElement as HTMLElement;
    const info = root.querySelector<HTMLButtonElement>('button[aria-label="Información sobre múltiples penalizaciones"]')!;
    expect(info.classList).toContain('text-ink-soft');
    info.click(); fixture.detectChanges(); await fixture.whenStable();
    const icon = root.querySelector('[role="dialog"] .pi-exclamation-triangle');
    expect(icon).not.toBeNull(); expect(icon?.classList).toContain('text-ink-soft');
    expect(root.querySelector('.text-fantasy-text')).toBeNull();
  });
  it('S78 penalties shows all missing fields inline on their focusable controls and clears each independently', () => {
    const root = fixture.nativeElement as HTMLElement;
    const toast = spyOn(TestBed.inject(MessageInfoService), 'showWarn');
    root.querySelector<HTMLButtonElement>('p-button.savePenalties button')!.click(); fixture.detectChanges();
    const fields = [
      ['select-races', 'Necesitas poner alguna carrera'],
      ['select-drivers', 'Necesitas poner el piloto'],
      ['select-penalty-severities', 'Necesitas poner alguna gravedad'],
    ];
    for (const [selector, message] of fields) {
      const control = root.querySelector<HTMLElement>(selector + ' [role="combobox"]');
      expect(control).not.toBeNull();
      expect(control?.tabIndex).toBeGreaterThanOrEqual(0);
      expect(control?.getAttribute('aria-invalid')).toBe('true');
      const ids = control?.getAttribute('aria-describedby')?.split(/\s+/) ?? [];
      expect(ids.length).toBeGreaterThan(0);
      const alerts = ids.map(id => root.querySelector('[id="' + id + '"]'));
      expect(alerts.some(alert => alert?.getAttribute('role') === 'alert' && alert.textContent?.includes(message))).toBeTrue();
      expect(root.textContent).toContain(message);
    }
    expect(toast).not.toHaveBeenCalled();
    const driver = driverPointsFixture.driver;
    component.onRaceChange(new Race(11, 'Carrera A', '', '', new Date(), driver.season, 0));
    fixture.changeDetectorRef.markForCheck(); fixture.detectChanges();
    expect(root.textContent).not.toContain(fields[0][1]);
    expect(root.textContent).toContain(fields[1][1]); expect(root.textContent).toContain(fields[2][1]);
    expect(root.querySelector('select-races [role="combobox"]')?.getAttribute('aria-invalid')).not.toBe('true');
    component.onDriverChange(driver); fixture.changeDetectorRef.markForCheck(); fixture.detectChanges();
    expect(root.textContent).not.toContain(fields[1][1]); expect(root.textContent).toContain(fields[2][1]);
    component.onPenaltySeverityChange({ id: 1, severity: 'Aviso' });
    fixture.changeDetectorRef.markForCheck(); fixture.detectChanges();
    expect(root.querySelector('[role="alert"]')).toBeNull();
    expect(root.querySelector('[aria-invalid="true"]')).toBeNull();
    TestBed.inject(HttpTestingController).expectNone(req => req.method === 'PUT');
  });

});
