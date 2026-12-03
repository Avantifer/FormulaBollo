import { inject, Injectable, signal } from '@angular/core';
import { catchError, defer, EMPTY, finalize, of, retry, tap, timeout } from 'rxjs';
import { environment } from '../../environments/environment';
import { Season } from '../models/season';
import { SeasonApiService } from './api/season-api.service';

function isSeason(value: unknown): value is Season {
  const season = value as Season | null;
  return !!season && Number.isInteger(season.id) && season.id > 0
    && Number.isInteger(season.number) && season.number > 0
    && typeof season.name === 'string' && season.name.trim().length > 0
    && (season.year === undefined || typeof season.year === 'string');
}

@Injectable({ providedIn: 'root' })
export class SeasonBootstrapService {
  private readonly seasonApi = inject(SeasonApiService);
  private readonly confirmedState = signal(false);
  private readonly pendingState = signal(false);
  private readonly failedState = signal(false);
  private readonly revisionState = signal(0);
  readonly confirmed = this.confirmedState.asReadonly();
  readonly pending = this.pendingState.asReadonly();
  readonly failed = this.failedState.asReadonly();
  readonly revision = this.revisionState.asReadonly();

  constructor() {
    try {
      const cached: unknown = JSON.parse(localStorage.getItem('actualSeason') ?? 'null');
      if (isSeason(cached)) environment.seasonActual = cached;
    } catch {
      // Storage is optional; the environment remains the synchronous fallback.
    }
  }

  load() {
    return defer(() => {
      if (this.pending()) return EMPTY;
      this.pendingState.set(true);
      return this.seasonApi.getActualSeason().pipe(
        timeout(3000),
        retry(1),
        tap(season => {
          const valid = isSeason(season);
          if (valid) {
            const previous = environment.seasonActual;
            environment.seasonActual = season;
            if (previous.id !== season.id || previous.number !== season.number
              || previous.name !== season.name || previous.year !== season.year) {
              this.revisionState.update(revision => revision + 1);
            }
            try {
              localStorage.setItem('actualSeason', JSON.stringify(season));
            } catch {
              // Confirmation and view renewal must also work without storage.
            }
          }
          this.confirmedState.set(valid);
          this.failedState.set(!valid);
        }),
        catchError(() => {
          this.confirmedState.set(false);
          this.failedState.set(true);
          return of(null);
        }),
        finalize(() => this.pendingState.set(false))
      );
    });
  }
}
