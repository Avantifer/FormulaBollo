import { ComponentFixture, TestBed } from '@angular/core/testing';
import { of, Subject, throwError } from 'rxjs';
import { driverPointsFixture, provideComponentTesting } from '../../../../testing/component-test-providers';
import { DriverApiService } from '../../../../shared/services/api/driver-api.service';
import { ResultApiService } from '../../../../shared/services/api/result-api.service';
import { DriverPoints } from '../../../../shared/models/driverPoints';
import { environment } from '../../../../environments/environment';
import { HomeDriversComponent } from './home-drivers.component';

// Empty/error and single-driver fallback regressions are covered in frontend-regressions.spec.ts.
describe('HomeDriversComponent ranking and retry', () => {
  let fixture: ComponentFixture<HomeDriversComponent>;
  let points: jasmine.SpyObj<ResultApiService>;
  let drivers: jasmine.SpyObj<DriverApiService>;
  const ranking = [driverPointsFixture, {
    ...driverPointsFixture, totalPoints: 18,
    driver: { ...driverPointsFixture.driver, id: 2, name: 'Segundo' }
  }, {
    ...driverPointsFixture, totalPoints: 10,
    driver: { ...driverPointsFixture.driver, id: 3, name: 'Tercero' }
  }];

  beforeEach(() => {
    points = jasmine.createSpyObj('ResultApiService', ['getAllDriverPoints']);
    drivers = jasmine.createSpyObj('DriverApiService', ['getAllDrivers']);
    points.getAllDriverPoints.and.returnValue(of(ranking));
    drivers.getAllDrivers.and.returnValue(of([]));
    TestBed.configureTestingModule({
      imports: [HomeDriversComponent],
      providers: [
        ...provideComponentTesting(),
        { provide: ResultApiService, useValue: points },
        { provide: DriverApiService, useValue: drivers }
      ]
    });
    fixture = TestBed.createComponent(HomeDriversComponent);
  });

  afterEach(() => fixture.destroy());

  it('shows loading until points arrive, then renders the ranking and podium order', async () => {
    const response = new Subject<DriverPoints[]>();
    points.getAllDriverPoints.and.returnValue(response);
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('p-skeleton')).not.toBeNull();
    response.next(ranking);
    await fixture.whenStable();
    expect(points.getAllDriverPoints).toHaveBeenCalledOnceWith(environment.seasonActual.number, 10);
    expect(drivers.getAllDrivers).not.toHaveBeenCalled();
    expect(Array.from(fixture.nativeElement.querySelectorAll('app-top3-drivers a'),
      (link: any) => link.querySelector('h3')?.textContent?.trim())).toEqual(ranking.map(point => point.driver.name));
    expect((fixture.componentInstance as any).driverPoints()).toEqual(ranking);
    expect(fixture.nativeElement.querySelector('p-skeleton')).toBeNull();
    expect(fixture.nativeElement.textContent).toContain('Segundo');
    expect(fixture.nativeElement.textContent).toContain('Tercero');
  });

  it('shows the full standings link after the podium on mobile and after the top ten from md', () => {
    fixture.detectChanges();
    const root: HTMLElement = fixture.nativeElement;
    const links = root.querySelectorAll<HTMLAnchorElement>('a[href="/drivers"]');
    expect(links.length).toBe(2);
    expect(links[0].parentElement?.classList.contains('md:hidden')).toBeTrue();
    expect(links[0]?.textContent).toContain('Ver clasificación completa');
    const top3 = root.querySelector('app-top3-drivers')!;
    const top10 = root.querySelector('app-top10-drivers')!;
    expect(top3.nextElementSibling?.contains(links[0])).toBeTrue();
    const desktopLink = links[1];
    expect(desktopLink).not.toBeNull();
    expect(desktopLink?.parentElement?.classList.contains('hidden')).toBeTrue();
    expect(desktopLink?.parentElement?.classList.contains('md:block')).toBeTrue();
    expect(desktopLink?.querySelector('i[aria-hidden="true"]')).not.toBeNull();
    expect(top10.querySelector('.drivers-top10')?.classList.contains('md:pb-0')).toBeTrue();
    expect(top10.querySelectorAll('.drivers-top10-container').length).toBe(3);
  });

  it('recovers through the rendered retry button after the API fails', async () => {
    points.getAllDriverPoints.and.returnValue(throwError(() => new Error('offline')));
    spyOn(console, 'error');
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[role="alert"]')).not.toBeNull();
    points.getAllDriverPoints.and.returnValue(of(ranking));
    fixture.nativeElement.querySelector('button').click();
    await fixture.whenStable();
    expect(points.getAllDriverPoints).toHaveBeenCalledTimes(2);
    expect(fixture.nativeElement.querySelector('[role="alert"]')).toBeNull();
    expect(fixture.nativeElement.textContent).toContain('Segundo');
  });

  it('cancels the pending request when the component is destroyed', () => {
    const response = new Subject<DriverPoints[]>();
    points.getAllDriverPoints.and.returnValue(response);
    fixture.detectChanges();
    fixture.destroy();
    expect(response.observed).toBeFalse();
    response.next(ranking);
    expect((fixture.componentInstance as any).driverPoints()).toEqual([]);
  });
});
