import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpTestingController } from '@angular/common/http/testing';
import { provideComponentTesting } from '../../../testing/component-test-providers';
import { SelectPenaltySeveritiesComponent } from './select-penalty-severities.component';

describe('SelectPenaltySeveritiesComponent', () => {
  let component: SelectPenaltySeveritiesComponent;
  let fixture: ComponentFixture<SelectPenaltySeveritiesComponent>;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [SelectPenaltySeveritiesComponent],
      providers: provideComponentTesting(),
    }).compileComponents();

    fixture = TestBed.createComponent(SelectPenaltySeveritiesComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  afterEach(() => {
    fixture?.destroy();
  });

  it('renders the custom severity items in the open select overlay', async () => {
    const severities = [{ id: 1, severity: 'Leve' }, { id: 2, severity: 'Grave' }];
    TestBed.inject(HttpTestingController).expectOne(request => request.url.endsWith('/penaltiesSeverity/all')).flush(severities);
    component.penaltySeveritiesForm.get('penaltySeverity')!.setValue(severities[0]);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.nativeElement.querySelector('[role="combobox"]').click();
    fixture.detectChanges();
    await fixture.whenStable();
    const options = fixture.nativeElement.querySelectorAll('[role="option"]') as NodeListOf<HTMLElement>;
    expect(options.length).toBe(2);
    expect(Array.from(options, option => option.querySelector('div.flex')?.textContent?.trim())).toEqual(['Leve', 'Grave']);
    expect(options[0].querySelector('i.pi-check')).not.toBeNull();
    expect(options[1].querySelector('i.pi-check')).toBeNull();
    expect(options[1].querySelector('div.w-\\[14px\\]')).not.toBeNull();
  });

  it('should create', () => {
    expect(component).toBeTruthy();
  });
});
