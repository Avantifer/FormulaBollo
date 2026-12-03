import { inject, Injectable, signal } from '@angular/core';
import { catchError, defer, EMPTY, finalize, of, retry, tap, timeout } from 'rxjs';
import { environment } from '../../environments/environment';
import { SeasonApiService } from './api/season-api.service';

@Injectable({ providedIn: 'root' })
export class SeasonBootstrapService {
  private readonly seasonApi = inject(SeasonApiService);
  private readonly confirmedState = signal(false);
  private readonly pendingState = signal(false);
  readonly confirmed = this.confirmedState.asReadonly();
  readonly pending = this.pendingState.asReadonly();

  load() {
    return defer(() => {
      if (this.pending()) return EMPTY;
      this.pendingState.set(true);
      return this.seasonApi.getActualSeason().pipe(
        timeout(3000),
        retry(1),
        tap(season => {
          const valid = !!season && Number.isInteger(season.id) && season.id > 0
            && Number.isInteger(season.number) && season.number > 0;
          if (valid) environment.seasonActual = season;
          this.confirmedState.set(valid);
        }),
        catchError(() => {
          this.confirmedState.set(false);
          return of(null);
        }),
        finalize(() => this.pendingState.set(false))
      );
    });
  }
}
