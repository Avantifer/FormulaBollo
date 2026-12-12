import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpTestingController } from '@angular/common/http/testing';
import { driverPointsFixture, provideComponentTesting } from '../../../../testing/component-test-providers';
import { Race } from '../../../../shared/models/race';
import { Result } from '../../../../shared/models/result';
import { Position } from '../../../../shared/models/position';
import { AdminResultsComponent } from './admin-results.component';

describe('AdminResultsComponent loading feedback', () => {
  const driver = driverPointsFixture.driver;
  const race = new Race(11, 'Carrera A', '', '', new Date('2026-05-01'), driver.season, 1);
  let fixture: ComponentFixture<AdminResultsComponent>;
  let http: HttpTestingController;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [AdminResultsComponent],
      providers: provideComponentTesting(),
    }).compileComponents();
    http = TestBed.inject(HttpTestingController);
    spyOn(console, 'error');
    fixture = TestBed.createComponent(AdminResultsComponent);
    fixture.detectChanges();
    http.expectOne(request => request.url.endsWith('/races/all')).flush([]);
    http.expectOne(request => request.url.endsWith('/drivers/all')).flush([driver]);
    await fixture.whenStable();
    fixture.detectChanges();
  });

  afterEach(() => {
    http.verify();
    fixture.destroy();
  });

  async function render(): Promise<void> {
    fixture.changeDetectorRef.markForCheck();
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  for (const fails of [false, true]) {
    it(`announces a busy results grid until the selected race load ${fails ? 'fails' : 'succeeds'}`, async () => {
      fixture.componentInstance.onRaceChange(race);
      const isLoad = (request: { url: string; method: string }) =>
        request.method === 'GET' && request.url.endsWith('/results/raceByPilots');
      const request = http.expectOne(isLoad);
      expect(request.request.params.get('raceId')).toBe(String(race.id));
      await render();
      const root = fixture.nativeElement as HTMLElement;
      const status = () => Array.from(root.querySelectorAll('[role="status"]'))
        .find(element => element.textContent?.trim() === 'Cargando resultados…');
      const grid = () => root.querySelector('[data-testid="classified-grid"]');
      expect(status()).toBeDefined();
      expect(grid()).not.toBeNull();
      expect(grid()?.closest('[aria-busy="true"]')).withContext('The grid itself or an ancestor is busy').not.toBeNull();
      if (fails) {
        request.flush('Failed', { status: 500, statusText: 'Server Error' });
        // The existing loader retries once before reporting failure.
        http.expectOne(isLoad).flush('Failed again', { status: 500, statusText: 'Server Error' });
      } else {
        request.flush([new Result(race, driver, new Position(1, 1, 25), 1, 1)], {
          headers: { 'X-Results-Version': 'version' },
        });
      }
      await render();
      expect(status()).toBeUndefined();
      expect(grid()).not.toBeNull();
      expect(grid()?.closest('[aria-busy="true"]')).toBeNull();
      if (!fails) expect(grid()?.textContent).toContain(driver.name);
    });
  }
});
