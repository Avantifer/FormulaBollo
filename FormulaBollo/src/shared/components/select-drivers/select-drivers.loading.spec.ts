import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpTestingController } from '@angular/common/http/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { By } from '@angular/platform-browser';
import { Select } from 'primeng/select';
import { driverPointsFixture, provideComponentTesting } from '../../../testing/component-test-providers';
import { SelectDriversComponent } from './select-drivers.component';

describe('SelectDriversComponent loading feedback', () => {
  let fixture: ComponentFixture<SelectDriversComponent>;
  let http: HttpTestingController;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [SelectDriversComponent],
      providers: provideComponentTesting(),
    }).compileComponents();
    http = TestBed.inject(HttpTestingController);
    spyOn(console, 'log');
    fixture = TestBed.createComponent(SelectDriversComponent);
    fixture.detectChanges();
  });

  afterEach(() => {
    http.verify();
    fixture.destroy();
  });

  for (const fails of [false, true]) {
    it(`shows PrimeNG loading and busy only until ${fails ? 'error' : 'success'}`, async () => {
      const request = http.expectOne(request => request.method === 'GET' && request.url.endsWith('/drivers/all'));
      await fixture.whenStable();
      fixture.detectChanges();
      const select = fixture.debugElement.query(By.directive(Select));
      expect((select.componentInstance as Select).loading).withContext('Pending HTTP').toBeTrue();
      const busy = () => select.nativeElement.getAttribute('aria-busy') === 'true'
        || select.nativeElement.closest('form')?.getAttribute('aria-busy') === 'true';
      expect(busy()).withContext('Pending HTTP').toBeTrue();
      if (fails) {
        // The current error callback rethrows via an RxJS timer. Drain it so the
        // loading assertions remain the failure, without requiring that rethrow.
        jasmine.clock().install();
        try {
          request.flush('Failed', { status: 500, statusText: 'Server Error' });
          try {
            jasmine.clock().tick(0);
          } catch (error) {
            if (!(error instanceof HttpErrorResponse) || error.status !== 500) throw error;
          }
        } finally {
          jasmine.clock().uninstall();
        }
      } else request.flush([driverPointsFixture.driver]);
      await fixture.whenStable();
      fixture.detectChanges();
      expect((select.componentInstance as Select).loading).withContext('Settled HTTP').toBeFalse();
      expect(busy()).withContext('Settled HTTP').toBeFalse();
      if (!fails) expect((select.componentInstance as Select).options).toEqual([driverPointsFixture.driver]);
    });
  }
});
