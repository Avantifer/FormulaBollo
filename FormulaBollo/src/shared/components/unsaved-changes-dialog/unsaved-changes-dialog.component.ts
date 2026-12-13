import { ChangeDetectionStrategy, Component, OnDestroy, signal } from '@angular/core';
import { ButtonModule } from 'primeng/button';
import { DialogModule } from 'primeng/dialog';
import { DividerModule } from 'primeng/divider';

@Component({
  selector: 'app-unsaved-changes-dialog',
  imports: [ButtonModule, DialogModule, DividerModule],
  template: `
    <p-dialog [visible]="visible()" (visibleChange)="onVisibleChange($event)"
      [modal]="true" [dismissableMask]="true" [closeOnEscape]="true" [closable]="true"
      closeAriaLabel="Cancelar"
      [style]="{ width: '30rem' }">
      <ng-template #header>
        <div class="flex items-center gap-3 mb-4">
          <div class="size-12 shrink-0 rounded-row bg-panel-alt flex items-center justify-center">
            <i class="pi pi-exclamation-triangle text-sector-down" style="font-size: var(--text-xl)"></i>
          </div>
          <h3 class="text-lg font-display uppercase text-ink">Cambios sin guardar</h3>
        </div>
      </ng-template>
      <span class="text-ink-soft block mb-8">Si continúas, perderás los cambios sin guardar.</span>
      <p-divider />
      <ng-template #footer>
        <p-button label="Cancelar" (onClick)="answer(false)" class="flex-1 min-w-0" />
        <p-button label="Descartar cambios" (onClick)="answer(true)" class="flex-1 min-w-0" />
      </ng-template>
    </p-dialog>
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class UnsavedChangesDialogComponent implements OnDestroy {
  readonly visible = signal(false);
  private resolve?: (discard: boolean) => void;
  private destroyed = false;

  confirm(hasChanges: boolean): boolean | Promise<boolean> {
    this.answer(false);
    if (this.destroyed) return false;
    if (!hasChanges) return true;
    this.visible.set(true);
    return new Promise<boolean>(resolve => { this.resolve = resolve; });
  }

  answer(discard: boolean): void {
    const resolve = this.resolve;
    this.resolve = undefined;
    this.visible.set(false);
    resolve?.(discard);
  }

  onVisibleChange(visible: boolean): void {
    if (!visible) this.answer(false);
  }

  ngOnDestroy(): void {
    this.destroyed = true;
    this.answer(false);
  }
}
