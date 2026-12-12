import { provideZonelessChangeDetection } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { UnsavedChangesDialogComponent } from './unsaved-changes-dialog.component';

describe('UnsavedChangesDialogComponent', () => {
  let fixture: ComponentFixture<UnsavedChangesDialogComponent>;
  let component: UnsavedChangesDialogComponent;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [UnsavedChangesDialogComponent],
      providers: [provideZonelessChangeDetection()],
    }).compileComponents();
    fixture = TestBed.createComponent(UnsavedChangesDialogComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  afterEach(() => fixture.destroy());

  async function render(): Promise<void> {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  function click(label: string): void {
    const buttons = Array.from(fixture.nativeElement.querySelectorAll('button')) as HTMLButtonElement[];
    const button = buttons.find(button => button.textContent?.trim() === label);
    expect(button).toBeDefined();
    button!.click();
  }

  it('continues immediately without showing a dialog when there are no changes', async () => {
    expect(component.confirm(false)).toBeTrue();
    await render();
    expect(fixture.nativeElement.querySelector('[role="dialog"]')).toBeNull();
  });

  for (const action of ['Cancelar', 'Descartar cambios']) {
    it(`resolves the pending decision after ${action}`, async () => {
      const decision = component.confirm(true);
      await render();
      click(action);
      await expectAsync(Promise.resolve(decision)).toBeResolvedTo(action === 'Descartar cambios');
    });
  }

  for (const action of ['Escape', 'máscara']) {
    it(`resolves as Cancelar when dismissed with ${action}`, async () => {
      const decision = component.confirm(true);
      await render();
      if (action === 'Escape') {
        document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
      } else {
        const mask = fixture.nativeElement.querySelector('.p-dialog-mask') as HTMLElement;
        expect(mask).not.toBeNull();
        mask.dispatchEvent(new MouseEvent('mousedown', { bubbles: true }));
      }
      await expectAsync(Promise.resolve(decision)).toBeResolvedTo(false);
    });
  }

  it('cancels the previous request and lets the user answer the new one', async () => {
    const previous = component.confirm(true);
    const current = component.confirm(true);
    await expectAsync(Promise.resolve(previous)).toBeResolvedTo(false);
    await render();
    click('Descartar cambios');
    await expectAsync(Promise.resolve(current)).toBeResolvedTo(true);
  });

  it('resolves a pending navigation as Cancelar when the view is destroyed', async () => {
    const decision = component.confirm(true);
    await render();
    fixture.destroy();
    await expectAsync(Promise.resolve(decision)).toBeResolvedTo(false);
  });
});
