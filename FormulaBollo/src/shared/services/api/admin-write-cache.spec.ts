import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { Race } from '../../models/race';
import { CacheService } from '../cache.service';
import { PenaltiesApiService } from './penalties-api.service';
import { RaceApiService } from './race-api.service';
import { ResultApiService } from './result-api.service';
import { SprintApiService } from './sprint-api.service';

describe('Admin write cache invalidation', () => {
  let http: HttpTestingController;
  let cache: CacheService;
  const race = new Race(12, 'GP', '', '', new Date(), environment.seasonActual, 0);
  const writes: [string, () => Observable<unknown>][] = [
    ['close race', () => TestBed.inject(RaceApiService).closeRace(race, [], 'v1')],
    ['delete results', () => TestBed.inject(ResultApiService).deleteResultsFromRace(12)],
    ['save sprints', () => TestBed.inject(SprintApiService).saveSprints([], 'v1')],
    ['delete sprints', () => TestBed.inject(SprintApiService).deleteSprintsFromRace(12)],
    ['save penalties', () => TestBed.inject(PenaltiesApiService).savePenalties([], 1, 12, 1)],
  ];

  beforeEach(() => {
    localStorage.clear();
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    http = TestBed.inject(HttpTestingController);
    cache = TestBed.inject(CacheService);
    cache.getCache().set('old rows', ['old']);
    spyOn(cache, 'clearCache').and.callThrough();
  });

  afterEach(() => { http.verify(); localStorage.clear(); });

  for (const [name, write] of writes) {
    it(`does not invalidate or send an unsubscribed ${name}`, () => {
      write();
      expect(cache.clearCache).not.toHaveBeenCalled();
      expect(cache.getCache().has('old rows')).toBeTrue();
      http.expectNone(() => true);
    });

    for (const outcome of ['success', 'error', 'cancel']) {
      it(`invalidates ${name} once on ${outcome}, retaining reads while pending`, () => {
        const request$ = write();
        const subscription = request$.subscribe({ error: () => {} });
        const request = http.expectOne(() => true);
        expect(cache.clearCache).not.toHaveBeenCalled();
        expect(cache.getCache().get('old rows')).toEqual(['old']);
        // A read completed while the write was pending must also be invalidated.
        cache.getCache().set('read during write', ['stale']);
        if (outcome === 'cancel') subscription.unsubscribe();
        else if (outcome === 'error') request.flush('Failed', { status: 500, statusText: 'Error' });
        else request.flush('Saved');
        subscription.unsubscribe();
        expect(cache.clearCache).toHaveBeenCalledTimes(1);
        expect(cache.getCache().size).toBe(0);
      });
    }
  }
});
