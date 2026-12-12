import { AbstractControl } from '@angular/forms';

export function confirmSelectionChange<T>(confirmation: boolean | Promise<boolean>,
  control: AbstractControl | null | undefined, previous: T | null | undefined,
  next: T | null | undefined, apply: () => void): void {
  const finish = (discard: boolean) => {
    control?.setValue((discard ? next : previous) ?? null, { emitEvent: false });
    if (discard) apply();
  };
  if (confirmation === true) finish(true);
  // Wait for the answer (or a synchronous rejection's microtask) so p-select has
  // finished updateModel before writing the confirmed selection back to it.
  else void Promise.resolve(confirmation).then(finish);
}
