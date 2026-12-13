import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideComponentTesting, driverPointsFixture } from '../../../../../testing/component-test-providers';
import { By } from '@angular/platform-browser';
import { Top10DriversComponent } from './top10-drivers.component';

describe('Top10DriversComponent', () => {
  let component: Top10DriversComponent;
  let fixture: ComponentFixture<Top10DriversComponent>;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [Top10DriversComponent],
      providers: provideComponentTesting(),
    }).compileComponents();

    fixture = TestBed.createComponent(Top10DriversComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  afterEach(() => {
    fixture?.destroy();
  });

  it('should create', () => {
    expect(component).toBeTruthy();
  });

  it('numbers fallback drivers by index and leaves vacant seats unnumbered', () => {
    fixture.componentRef.setInput('top10', ['Uno', 'Dos', 'Tres', 'Driver', 'Vacante', 'vAcAnTe12', 'Vacante real'].map((name, id) => ({ ...driverPointsFixture.driver, id, name })));
    fixture.detectChanges();
    const positions: HTMLElement[] = Array.from(fixture.nativeElement.querySelectorAll('.drivers-top10-start > span:first-child'));
    expect(positions.map(position => position.textContent?.trim())).toEqual(['4', '', '', '7']);
    expect(fixture.nativeElement.querySelectorAll('.drivers-top10-container').length).toBe(4);
  });

  for (const rank of [0, undefined, null]) {
    it('keeps the API row without a falsy position: ' + rank, () => {
      fixture.componentRef.setInput('top10', [driverPointsFixture, driverPointsFixture, driverPointsFixture, { ...driverPointsFixture, rank }]);
      fixture.detectChanges();
      const positions = fixture.nativeElement.querySelectorAll('.drivers-top10-start > span:first-child');
      expect(positions.length).toBe(1);
      expect(positions[0].textContent.trim()).toBe('');
      expect(fixture.nativeElement.querySelectorAll('.drivers-top10-container').length).toBe(1);
    });
  }

  it('uses API competition ranks in the home standings instead of row indexes', () => {
    fixture.componentRef.setInput('top10', [1, 2, 2, 4].map((rank, index) => Object.assign({
      ...driverPointsFixture, totalPoints: 50,
      driver: { ...driverPointsFixture.driver, id: index + 1, name: 'Driver ' + index }
    }, { rank })));
    fixture.detectChanges();
    const positions: HTMLElement[] = Array.from(fixture.nativeElement.querySelectorAll('.drivers-top10-start > span:first-child'));
    expect(positions.map(position => position.textContent?.trim())).toEqual(['4']);
  });

  it('renders a focusable driver link without custom navigation handlers or nested controls', () => {
    fixture.componentRef.setInput('top10', [driverPointsFixture, driverPointsFixture, driverPointsFixture, driverPointsFixture]);
    fixture.detectChanges();

    const link = fixture.debugElement.query(By.css('.drivers-top10-container'));
    const element: HTMLAnchorElement = link.nativeElement;
    expect(element.tagName).toBe('A');
    expect(element.getAttribute('href')).toBe('/drivers/Piloto_de_prueba');
    expect(element.tabIndex).toBe(0);
    expect(element.classList.contains('flex')).toBeTrue();
    expect(element.querySelector('a, button')).toBeNull();
    // RouterLink supplies the only click listener; navigation has no template handlers.
    expect(link.listeners.filter(listener => listener.name === 'click').length).toBe(1);
    expect(link.listeners.some(listener => listener.name.startsWith('keydown'))).toBeFalse();
  });

  it('renders accessible position changes only for advanced and dropped drivers', () => {
    fixture.componentRef.setInput('top10', [driverPointsFixture, driverPointsFixture, driverPointsFixture, {
      ...driverPointsFixture,
      positionChange: 'ADVANCED',
      positionChangeAmount: 2,
    }, {
      ...driverPointsFixture,
      positionChange: 'DROPPED',
      positionChangeAmount: 1,
    }, driverPointsFixture]);
    fixture.detectChanges();

    const rows = fixture.nativeElement.querySelectorAll('.drivers-top10-container');
    expect(rows[0].querySelector('.sr-only').textContent).toBe('Sube 2 puestos');
    expect(rows[1].querySelector('.sr-only').textContent).toBe('Baja 1 puesto');
    expect(rows[2].querySelector('.sr-only')).toBeNull();
    expect(fixture.nativeElement.querySelectorAll('.sr-only').length).toBe(2);
  });

  it('renders every row as a link without headings', () => {
    fixture.componentRef.setInput('top10', [driverPointsFixture, driverPointsFixture, driverPointsFixture, driverPointsFixture, {
      ...driverPointsFixture,
      driver: { ...driverPointsFixture.driver, id: 2, name: 'Segundo piloto' },
    }]);
    fixture.detectChanges();

    const rows = fixture.nativeElement.querySelectorAll('.drivers-top10-container');
    expect(rows.length).toBe(2);
    for (const row of rows) {
      expect(row.matches('a[href]')).toBeTrue();
      expect(row.querySelector('h1, h2, h3, h4, h5, h6')).toBeNull();
    }
  });
});
