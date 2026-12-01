import { MessageInfoService } from '../../../../shared/services/toastInfo.service';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpTestingController } from '@angular/common/http/testing';
import { driverPointsFixture, provideComponentTesting } from '../../../../testing/component-test-providers';
import { Penalty } from '../../../../shared/models/penalty';
import { Race } from '../../../../shared/models/race';
import { AdminPenaltiesComponent } from './admin-penalties.component';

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
      .flush([new Penalty(1, race, driver, 'Motivo existente.', severity, driver.season)]);
    expect(component.penaltiesToShow()).toBe('Motivo existente.');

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
