import { Injectable } from '@angular/core';
import { PreloadingStrategy, Route } from '@angular/router';
import { defer, Observable, of, switchMap } from 'rxjs';

@Injectable({ providedIn: 'root' })
export class SelectivePreloadStrategy implements PreloadingStrategy {
  preload(route: Route, load: () => Observable<any>): Observable<any> {
    return defer(() => {
      if (route.data?.['preload'] !== true || this.constrainedConnection()) return of(null);
      return new Observable<void>(subscriber => {
        let idle: number | undefined;
        let timer: ReturnType<typeof setTimeout> | undefined;
        const ready = () => { subscriber.next(); subscriber.complete(); };
        const schedule = () => {
          if (typeof window.requestIdleCallback === 'function') idle = window.requestIdleCallback(ready);
          else timer = setTimeout(ready, 0);
        };
        if (document.readyState === 'complete') schedule();
        else window.addEventListener('load', schedule, { once: true });
        return () => {
          window.removeEventListener('load', schedule);
          if (idle !== undefined) window.cancelIdleCallback(idle);
          if (timer !== undefined) clearTimeout(timer);
        };
      }).pipe(switchMap(() => this.constrainedConnection() ? of(null) : load()));
    });
  }

  private constrainedConnection(): boolean {
    const connection = (navigator as Navigator & {
      connection?: { saveData?: boolean; effectiveType?: string };
    }).connection;
    return connection?.saveData === true || connection?.effectiveType === '2g'
      || connection?.effectiveType === 'slow-2g';
  }
}
