import { CanDeactivateFn } from '@angular/router';
import { readSessionToken } from '../services/authJWT.service';

export interface UnsavedChangesComponent {
  confirmDiscard(): boolean | Promise<boolean>;
}

export const unsavedChangesGuard: CanDeactivateFn<UnsavedChangesComponent> = component =>
  readSessionToken() === null || component.confirmDiscard();
