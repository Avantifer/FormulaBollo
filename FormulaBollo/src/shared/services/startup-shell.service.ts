import { DOCUMENT } from '@angular/common';
import { afterNextRender, DestroyRef, inject, Injectable, Injector } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { NavigationCancel, NavigationEnd, NavigationError, Router } from '@angular/router';
import { filter, take } from 'rxjs';

@Injectable({ providedIn: 'root' })
export class StartupShellService {
  private readonly document = inject(DOCUMENT);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private readonly destroyRef = inject(DestroyRef);

  watch(): void {
    const shell = this.document.getElementById('startup-shell');
    if (!shell) return;
    const root = shell.parentElement?.querySelector('app-root');
    this.router.events.pipe(
      filter(event => event instanceof NavigationEnd || event instanceof NavigationCancel || event instanceof NavigationError),
      take(1),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe(() => {
      // NavigationEnd includes lazy loading, but the zoneless render is still queued.
      afterNextRender(() => {
        root?.removeAttribute('aria-hidden');
        root?.removeAttribute('inert');
        shell.remove();
      }, { injector: this.injector });
    });
  }
}
