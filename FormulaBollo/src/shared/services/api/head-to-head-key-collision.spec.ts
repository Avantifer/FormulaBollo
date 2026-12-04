import { TestBed } from '@angular/core/testing';
import { provideHttpClient, withXhr } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { StatisticsHeadToHead } from '../../models/statistics';
import { CacheService } from '../cache.service';
import { StatisticsApiService } from './statistics-api.service';

describe('Statistics duel key collision', () => {
  let service: StatisticsApiService;
  let http: HttpTestingController;

  beforeEach(() => {
    localStorage.clear();
    TestBed.configureTestingModule({ providers: [provideHttpClient(withXhr()), provideHttpClientTesting()] });
    TestBed.inject(CacheService).updateVersion(1);
    service = TestBed.inject(StatisticsApiService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    http.verify();
    TestBed.inject(CacheService).clearCache();
  });

  it('loads distinct duels whose hyphenated names collide in a concatenated key', () => {
    const first: StatisticsHeadToHead = {
      season: 3, a: 'Luma-Neri', b: 'Vela', aheadA: 1, aheadB: 0,
      comparable: 1, bothDnf: 0, pointsA: 25, pointsB: 18, races: []
    };
    const second: StatisticsHeadToHead = { ...first, a: 'Luma', b: 'Neri-Vela', pointsA: 10 };
    service.getHeadToHead(3, 'Luma-Neri', 'Vela').subscribe();
    http.expectOne(request => request.url.endsWith('/statistics/headToHead')
      && request.params.get('a') === 'Luma-Neri' && request.params.get('b') === 'Vela').flush(first);

    const received = jasmine.createSpy('second duel');
    service.getHeadToHead(3, 'Luma', 'Neri-Vela').subscribe(received);

    const requests = http.match(request => request.url.endsWith('/statistics/headToHead')
      && request.params.get('season') === '3'
      && request.params.get('a') === 'Luma' && request.params.get('b') === 'Neri-Vela');
    expect(requests.length).withContext('A distinct duel must issue its own HTTP request').toBe(1);
    requests.forEach(request => request.flush(second));
    expect(received).toHaveBeenCalledOnceWith(second);
  });
});
