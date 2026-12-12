import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpTestingController } from '@angular/common/http/testing';
import { By } from '@angular/platform-browser';
import { Select } from 'primeng/select';
import { provideComponentTesting } from '../../../testing/component-test-providers';
import { SelectPenaltySeveritiesComponent } from './select-penalty-severities.component';

describe('SelectPenaltySeveritiesComponent loading feedback', () => {
  let fixture: ComponentFixture<SelectPenaltySeveritiesComponent>;
  let http: HttpTestingController;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [SelectPenaltySeveritiesComponent],
      providers: provideComponentTesting(),
    }).compileComponents();
    http = TestBed.inject(HttpTestingController);
    spyOn(console, 'error');
    fixture = TestBed.createComponent(SelectPenaltySeveritiesComponent);
    fixture.detectChanges();
  });

  afterEach(() => {
    http.verify();
    fixture.destroy();
  });

  for (const fails of [false, true]) {
    it(`shows PrimeNG loading and busy only until ${fails ? 'error' : 'success'}`, async () => {
      const request = http.expectOne(request => request.method === 'GET' && request.url.endsWith('/penaltiesSeverity/all'));
      await fixture.whenStable();
      fixture.detectChanges();
      const select = fixture.debugElement.query(By.directive(Select));
      expect((select.componentInstance as Select).loading).withContext('Pending HTTP').toBeTrue();
      const busy = () => select.nativeElement.getAttribute('aria-busy') === 'true'
        || select.nativeElement.closest('form')?.getAttribute('aria-busy') === 'true';
      expect(busy()).withContext('Pending HTTP').toBeTrue();
      const severity = { id: 3, severity: 'Grave' };
      if (fails) request.flush('Failed', { status: 500, statusText: 'Server Error' });
      else request.flush([severity]);
      await fixture.whenStable();
      fixture.detectChanges();
      expect((select.componentInstance as Select).loading).withContext('Settled HTTP').toBeFalse();
      expect(busy()).withContext('Settled HTTP').toBeFalse();
      if (!fails) expect((select.componentInstance as Select).options).toEqual([severity]);
    });
  }
});
