import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpTestingController } from '@angular/common/http/testing';
import { By } from '@angular/platform-browser';
import { Select } from 'primeng/select';
import { driverPointsFixture, provideComponentTesting } from '../../../testing/component-test-providers';
import { Race } from '../../models/race';
import { SelectRacesComponent } from './select-races.component';

describe('SelectRacesComponent loading feedback', () => {
  const season = driverPointsFixture.driver.season;
  const race = new Race(11, 'Carrera A', '', '', new Date('2026-05-01'), season, 1);
  let fixture: ComponentFixture<SelectRacesComponent>;
  let http: HttpTestingController;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [SelectRacesComponent],
      providers: provideComponentTesting(),
    }).compileComponents();
    http = TestBed.inject(HttpTestingController);
    spyOn(console, 'error');
    fixture = TestBed.createComponent(SelectRacesComponent);
    fixture.componentRef.setInput('season', season);
  });

  afterEach(() => {
    http.verify();
    fixture.destroy();
  });

  for (const fantasyTeam of [false, true]) {
    for (const fails of [false, true]) {
      it(`shows PrimeNG loading and busy only until ${fails ? 'error' : 'success'} (fantasyTeam=${fantasyTeam})`, async () => {
        fixture.componentRef.setInput('fantasyTeam', fantasyTeam);
        fixture.detectChanges();
        const endpoint = fantasyTeam ? '/races/allFinishedAndActual' : '/races/all';
        const request = http.expectOne(request => request.method === 'GET' && request.url.endsWith(endpoint));
        await fixture.whenStable();
        fixture.detectChanges();
        const select = fixture.debugElement.query(By.directive(Select));
        // PrimeNG 21 Select exposes a boolean loading input, used by its spinner template.
        expect((select.componentInstance as Select).loading).withContext('Pending HTTP').toBeTrue();
        const busy = () => select.nativeElement.getAttribute('aria-busy') === 'true'
          || select.nativeElement.closest('form')?.getAttribute('aria-busy') === 'true';
        expect(busy()).withContext('Pending HTTP').toBeTrue();
        if (fails) request.flush('Failed', { status: 500, statusText: 'Server Error' });
        else request.flush([race]);
        await fixture.whenStable();
        fixture.detectChanges();
        expect((select.componentInstance as Select).loading).withContext('Settled HTTP').toBeFalse();
        expect(busy()).withContext('Settled HTTP').toBeFalse();
        expect(fixture.componentInstance.loading()).withContext('Fantasy team must also finish loading').toBeFalse();
        if (!fails) expect((select.componentInstance as Select).options).toEqual([race]);
      });
    }
  }
});
