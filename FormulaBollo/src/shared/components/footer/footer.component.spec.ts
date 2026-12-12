import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideComponentTesting } from '../../../testing/component-test-providers';
import { FooterComponent } from './footer.component';
import { FANTASY_BUDGET, formatMoney } from '../../../app/components/fantasy/fantasy-team/fantasy-team.helpers';

describe('FooterComponent', () => {
  let component: FooterComponent;
  let fixture: ComponentFixture<FooterComponent>;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [FooterComponent],
      providers: provideComponentTesting(),
    }).compileComponents();

    fixture = TestBed.createComponent(FooterComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  afterEach(() => {
    fixture?.destroy();
  });

  it('should create', () => {
    expect(component).toBeTruthy();
  });

  it('renders the footer landmark', () => {
    expect(fixture.nativeElement.querySelectorAll('footer').length).toBe(1);
  });

  const informationColumn = (): HTMLElement => Array.from((fixture.nativeElement as HTMLElement).querySelectorAll<HTMLElement>('.flex-col'))
    .find(column => column.querySelector('h3')?.textContent.trim() === 'Información') as HTMLElement;

  it('renders Fantasy information as text', () => {
    component.isFantasy.set(true);
    component.putItemsHeader();
    fixture.detectChanges();

    expect(informationColumn().querySelector('button, a')).toBeNull();
    expect(Array.from(informationColumn().children)
      .slice(1)
      .map(element => element.textContent?.trim()))
      .toEqual([`Presupuesto: ${formatMoney(FANTASY_BUDGET)}`, 'Precios dinámicos', 'Liga competitiva']);
  });

  it('renders league information as links', () => {
    component.isFantasy.set(false);
    component.putItemsHeader();
    fixture.detectChanges();
    const links = Array.from(informationColumn().querySelectorAll<HTMLAnchorElement>('a'));

    expect(links.length).toBe(3);
    expect(links.map(link => link.getAttribute('href'))).toEqual(['/statute', '/statistics', '/results']);
  });
});
