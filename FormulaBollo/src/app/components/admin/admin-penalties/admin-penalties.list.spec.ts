import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpTestingController } from '@angular/common/http/testing';
import { By } from '@angular/platform-browser';
import { Table } from 'primeng/table';
import { driverPointsFixture, provideComponentTesting } from '../../../../testing/component-test-providers';
import { Penalty } from '../../../../shared/models/penalty';
import { Race } from '../../../../shared/models/race';
import { PenaltiesApiService } from '../../../../shared/services/api/penalties-api.service';
import { CacheService } from '../../../../shared/services/cache.service';
import { AdminPenaltiesComponent } from './admin-penalties.component';

describe('AdminPenaltiesComponent existing penalties list', () => {
  const driver = driverPointsFixture.driver;
  const race = new Race(11, 'Carrera A', '', '', new Date('2026-05-01'), driver.season, 1);
  const severity = { id: 3, severity: 'Grave' };
  const oldRow = new Penalty(1, race, driver, 'Motivo anterior', severity, driver.season);
  const newRow = new Penalty(2, race, driver, 'Motivo actualizado', severity, driver.season);
  const isList = (request: { url: string; method: string }) =>
    request.method === 'GET' && request.url.endsWith('/penalties/totalPerDriver');
  const isSave = (request: { url: string; method: string }) =>
    request.method === 'PUT' && request.url.endsWith('/penalties/save');
  const emptyMessage = 'No hay penalizaciones registradas.';
  let fixture: ComponentFixture<AdminPenaltiesComponent>;
  let http: HttpTestingController;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [AdminPenaltiesComponent],
      providers: provideComponentTesting(),
    }).compileComponents();
    http = TestBed.inject(HttpTestingController);
    spyOn(console, 'error');
    fixture = TestBed.createComponent(AdminPenaltiesComponent);
    fixture.detectChanges();
    // Keep the selectors idle; these specs control the selected group explicitly.
    http.expectOne(request => request.url.endsWith('/races/all')).flush([]);
    http.expectOne(request => request.url.endsWith('/drivers/all')).flush([]);
    http.expectOne(request => request.url.endsWith('/penaltiesSeverity/all')).flush([]);
  });

  afterEach(() => {
    http.verify();
    fixture.destroy();
  });

  const root = (): HTMLElement => fixture.nativeElement;
  const table = (): HTMLElement | null => root().querySelector('p-table');
  const rows = () => Array.from(root().querySelectorAll('p-table tbody tr'));
  const status = () => Array.from(root().querySelectorAll('[role="status"]'))
    .find(element => element.textContent?.trim() === 'Cargando penalizaciones…');

  async function render(): Promise<void> {
    fixture.changeDetectorRef.markForCheck();
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  async function loadGroup(): Promise<void> {
    const component = fixture.componentInstance;
    component.onRaceChange(race);
    component.onDriverChange(driver);
    component.onPenaltySeverityChange(severity);
    http.expectOne(request => request.url.endsWith('/penalties/perDriverPerRace')).flush([oldRow]);
    await render();
  }

  async function editAndSave(text: string): Promise<void> {
    const textarea = root().querySelector('textarea')!;
    textarea.value = text;
    textarea.dispatchEvent(new Event('input', { bubbles: true }));
    await render();
    root().querySelector<HTMLButtonElement>('p-button.savePenalties button')!.click();
    await render();
  }

  it('announces the pending list, marks its table area busy and hides the empty message', async () => {
    const pending = http.expectOne(isList);
    await render();
    expect(status()).toBeDefined();
    expect(table()?.closest('[aria-busy="true"]')).withContext('The table itself or an ancestor is busy').not.toBeNull();
    expect(root().textContent).not.toContain(emptyMessage);
    pending.flush([oldRow]);
    await render();
    expect(status()).toBeUndefined();
    expect(table()?.closest('[aria-busy="true"]')).toBeNull();
    expect(rows().some(row => row.textContent?.includes(oldRow.reason))).toBeTrue();
  });

  it('renders the successful empty message inside the table body', async () => {
    http.expectOne(isList).flush([]);
    await render();
    expect(root().querySelector('p-table tbody')?.textContent).toContain(emptyMessage);
    expect(status()).toBeUndefined();
  });

  it('retries the list error independently of the textarea error and renders the server rows', async () => {
    http.expectOne(isList).flush('List failed', { status: 500, statusText: 'Server Error' });
    const component = fixture.componentInstance;
    component.onRaceChange(race);
    component.onDriverChange(driver);
    component.onPenaltySeverityChange(severity);
    http.expectOne(request => request.url.endsWith('/penalties/perDriverPerRace'))
      .flush('Group failed', { status: 500, statusText: 'Server Error' });
    await render();
    const message = 'No se pudieron cargar las penalizaciones existentes.';
    const alert = Array.from(root().querySelectorAll('[role="alert"]'))
      .find(element => element.textContent?.trim() === message);
    expect(alert).withContext('The list has its own error announcement').toBeDefined();
    expect(root().textContent).not.toContain(emptyMessage);
    expect(status()).toBeUndefined();
    expect(table()?.closest('[aria-busy="true"]')).toBeNull();
    // The textarea has another Reintentar: only use the control beside this alert.
    const retry = Array.from(alert?.parentElement?.querySelectorAll('button') ?? [])
      .find(button => button.textContent?.trim() === 'Reintentar');
    expect(retry).withContext('Retry next to the existing-list error').toBeDefined();
    if (!retry) return;
    retry.click();
    const pending = http.expectOne(isList);
    http.expectNone(request => request.url.endsWith('/penalties/perDriverPerRace'));
    await render();
    expect(status()).toBeDefined();
    expect(root().textContent).not.toContain(emptyMessage);
    pending.flush([newRow]);
    await render();
    expect(rows().some(row => row.textContent?.includes(newRow.reason))).toBeTrue();
    expect(root().textContent).not.toContain(message);
    expect(root().querySelector('#penalty-load-error')).not.toBeNull();
  });

  it('fetches and renders the server list after saving a group', async () => {
    http.expectOne(isList).flush([oldRow]);
    await loadGroup();
    await editAndSave(newRow.reason);
    const save = http.expectOne(isSave);
    http.expectNone(isList);
    save.flush('Guardado');
    http.expectOne(isList).flush([newRow]);
    await render();
    expect(rows().length).toBe(1);
    expect(rows()[0]?.textContent).toContain(newRow.reason);
    expect(table()?.textContent).not.toContain(oldRow.reason);
  });

  it('refreshes the server list after confirming deletion with an empty save', async () => {
    http.expectOne(isList).flush([oldRow]);
    await loadGroup();
    await editAndSave('');
    http.expectNone(isSave);
    const dialog = root().querySelector('[role="dialog"]');
    expect(dialog).not.toBeNull();
    const confirm = Array.from(dialog?.querySelectorAll('button') ?? [])
      .find(button => button.textContent?.trim() === 'Borrar');
    expect(confirm).toBeDefined();
    confirm?.click();
    const save = http.expectOne(isSave);
    expect(save.request.body).toEqual([]);
    http.expectNone(isList);
    save.flush('Borrado');
    http.expectOne(isList).flush([]);
    await render();
    expect(table()?.textContent).not.toContain(oldRow.reason);
    expect(root().querySelector('p-table tbody')?.textContent).toContain(emptyMessage);
  });

  it('makes a fresh GET after save even when an intervening GET cached old data during the PUT', async () => {
    http.expectOne(isList).flush([oldRow]);
    await loadGroup();
    await editAndSave(newRow.reason);
    const save = http.expectOne(isSave);
    // An independent publication can invalidate the cache while the write is pending.
    TestBed.inject(CacheService).updateVersion(42);
    const cachedRows: Penalty[][] = [];
    TestBed.inject(PenaltiesApiService).getPenaltiesPerDriver().subscribe(rows => cachedRows.push(rows));
    http.expectOne(isList).flush([oldRow]);
    expect(cachedRows).toEqual([[oldRow]]);
    expect(Array.from(TestBed.inject(CacheService).getCache().values())).toContain(cachedRows[0]);
    save.flush('Guardado');
    // A cached observable is insufficient: this must be an actual backend request.
    http.expectOne(isList).flush([newRow]);
    await render();
    expect(rows().length).toBe(1);
    expect(rows()[0]?.textContent).toContain(newRow.reason);
    expect(table()?.textContent).not.toContain(oldRow.reason);
  });

  it('keeps the existing list without reloading when saving fails', async () => {
    http.expectOne(isList).flush([oldRow]);
    await loadGroup();
    await editAndSave(newRow.reason);
    http.expectOne(isSave).flush('Save failed', { status: 500, statusText: 'Server Error' });
    await render();
    http.expectNone(isList);
    expect(rows().length).toBe(1);
    expect(rows()[0]?.textContent).toContain(oldRow.reason);
    expect(table()?.textContent).not.toContain(newRow.reason);
  });

  it('renders ten of twelve penalties per page and offers pagination', async () => {
    const penalties = Array.from({ length: 12 }, (_, index) => ({ ...oldRow, id: index + 1, reason: `Motivo ${index + 1}` }));
    http.expectOne(isList).flush(penalties);
    await render();
    expect(rows().length).toBe(10);
    expect(rows().map(row => row.querySelectorAll('td')[3]?.textContent?.trim()))
      .toEqual(penalties.slice(0, 10).map(penalty => penalty.reason));
    expect(root().querySelector('p-paginator')).not.toBeNull();
    const primeTable = fixture.debugElement.query(By.directive(Table)).componentInstance as Table;
    expect(primeTable.rows).toBe(10);
  });
});
