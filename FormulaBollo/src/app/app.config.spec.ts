import { ApplicationInitStatus } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { environment } from '../environments/environment';
import { Season } from '../shared/models/season';
import { CacheService } from '../shared/services/cache.service';
import { appConfig } from './app.config';

describe('Current season app initializer', () => {
  const storage = localStorage;
  let originalSeason: Season;
  let http: HttpTestingController;
  let status: ApplicationInitStatus;

  beforeEach(() => {
    originalSeason = environment.seasonActual;
    storage.clear();
    jasmine.clock().install();
    TestBed.configureTestingModule({ providers: [appConfig.providers, provideHttpClientTesting()] });
  });

  afterEach(() => {
    environment.seasonActual = originalSeason;
    TestBed.inject(CacheService).clearCache();
    jasmine.clock().uninstall();
    http.verify();
    storage.clear();
  });

  function start() {
    // TestBed runs the real app initializers when it creates its injector.
    http = TestBed.inject(HttpTestingController);
    status = TestBed.inject(ApplicationInitStatus);
    return http.expectOne({ method: 'GET', url: `${environment.apiUrl}/seasons/actual` });
  }

  it('completes startup while the server season is still pending', async () => {
    const request = start();
    expect(status.done).toBeTrue();
    expect(environment.seasonActual).toBe(originalSeason);
    const season = { id: 8, name: 'Temporada 8', number: 8, year: '2027' };
    request.flush(season);
    await status.donePromise;
    expect(status.done).toBeTrue();
    expect(environment.seasonActual).toEqual(season);
  });

  it('keeps the fallback and completes startup on HTTP error', async () => {
    start().flush(null, { status: 500, statusText: 'Server error' });
    http.expectOne(`${environment.apiUrl}/seasons/actual`).flush(null, { status: 500, statusText: 'Server error' });
    await status.donePromise;
    expect(environment.seasonActual).toBe(originalSeason);
    expect(status.done).toBeTrue();
  });

  for (const body of [null, '', {}, { id: 0, number: 4 }, { id: 4, number: -1 },
    { id: 1.5, number: 4 }, { id: 4, number: 2.5 }, { id: '4', number: 4 }, { id: 4 }]) {
    it(`keeps the fallback and completes startup for body ${JSON.stringify(body)}`, async () => {
      start().flush(body);
      await status.donePromise;
      expect(environment.seasonActual).toBe(originalSeason);
      expect(status.done).toBeTrue();
    });
  }

  it('times out each background attempt after three seconds, keeping the fallback after one retry', async () => {
    const request = start();
    jasmine.clock().tick(2999);
    expect(status.done).toBeTrue();
    expect(request.cancelled).toBeFalse();
    jasmine.clock().tick(1);
    expect(request.cancelled).toBeTrue();
    const retry = http.expectOne(`${environment.apiUrl}/seasons/actual`);
    jasmine.clock().tick(2999);
    expect(retry.cancelled).toBeFalse();
    expect(status.done).toBeTrue();
    jasmine.clock().tick(1);
    expect(retry.cancelled).toBeTrue();
    await status.donePromise;
    expect(environment.seasonActual).toBe(originalSeason);
    expect(status.done).toBeTrue();
  });

  it('applies the last valid season synchronously and persists the refresh', async () => {
    const cached = { id: 8, name: 'Temporada 8', number: 8 };
    localStorage.setItem('actualSeason', JSON.stringify(cached));
    const season = { id: 9, name: 'Temporada 9', number: 9 };
    const request = start();
    expect(environment.seasonActual).toEqual(cached);
    expect(status.done).toBeTrue();
    request.flush(season);
    await status.donePromise;
    expect(environment.seasonActual).toEqual(season);
    expect(JSON.parse(localStorage.getItem('actualSeason')!)).toEqual(season);
  });

  for (const stored of ['broken JSON', 'null', '[]', '{}',
    '{"id":4,"number":4}', '{"id":4,"number":4,"name":false}',
    '{"id":4,"number":4,"name":" "}', '{"id":4,"number":4,"name":"Season","year":7}',
    '{"id":0,"number":4,"name":"Season"}', '{"id":4,"number":1.5,"name":"Season"}',
    '{"id":"4","number":4,"name":"Season"}']) {
    it(`ignores invalid persisted season ${stored}`, () => {
      localStorage.setItem('actualSeason', stored);
      const request = start();
      expect(environment.seasonActual).toBe(originalSeason);
      request.flush(null);
      expect(localStorage.getItem('actualSeason')).toBe(stored);
    });
  }

  for (const operation of ['read', 'write', 'access'] as const) {
    it(`confirms in memory when storage ${operation} throws`, () => {
      if (operation === 'access') spyOnProperty(window, 'localStorage', 'get').and.throwError('denied');
      else spyOn(Storage.prototype, operation === 'read' ? 'getItem' : 'setItem').and.throwError('denied');
      const request = start();
      expect(status.done).toBeTrue();
      expect(environment.seasonActual).toBe(originalSeason);
      const season = { id: 9, name: 'Temporada 9', number: 9 };
      request.flush(season);
      expect(environment.seasonActual).toEqual(season);
    });
  }

  it('keeps the last known season on refresh failure without treating it as confirmed', () => {
    const cached = { id: 8, name: 'Temporada 8', number: 8 };
    localStorage.setItem('actualSeason', JSON.stringify(cached));
    start().flush(null);
    expect(environment.seasonActual).toEqual(cached);
    expect(JSON.parse(localStorage.getItem('actualSeason')!)).toEqual(cached);
  });
});
