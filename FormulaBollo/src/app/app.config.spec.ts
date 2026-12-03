import { ApplicationInitStatus } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { environment } from '../environments/environment';
import { Season } from '../shared/models/season';
import { CacheService } from '../shared/services/cache.service';
import { appConfig } from './app.config';

describe('Current season app initializer', () => {
  let originalSeason: Season;
  let http: HttpTestingController;
  let status: ApplicationInitStatus;

  beforeEach(() => {
    originalSeason = environment.seasonActual;
    jasmine.clock().install();
    TestBed.configureTestingModule({ providers: [appConfig.providers, provideHttpClientTesting()] });
  });

  afterEach(() => {
    environment.seasonActual = originalSeason;
    TestBed.inject(CacheService).clearCache();
    jasmine.clock().uninstall();
    http.verify();
  });

  function start() {
    // TestBed runs the real app initializers when it creates its injector.
    http = TestBed.inject(HttpTestingController);
    status = TestBed.inject(ApplicationInitStatus);
    return http.expectOne({ method: 'GET', url: `${environment.apiUrl}/seasons/actual` });
  }

  it('waits for the server season before completing startup', async () => {
    const request = start();
    expect(status.done).toBeFalse();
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

  it('times out each attempt after three seconds and starts with the fallback after one retry', async () => {
    const request = start();
    jasmine.clock().tick(2999);
    expect(status.done).toBeFalse();
    expect(request.cancelled).toBeFalse();
    jasmine.clock().tick(1);
    expect(request.cancelled).toBeTrue();
    const retry = http.expectOne(`${environment.apiUrl}/seasons/actual`);
    jasmine.clock().tick(2999);
    expect(retry.cancelled).toBeFalse();
    expect(status.done).toBeFalse();
    jasmine.clock().tick(1);
    expect(retry.cancelled).toBeTrue();
    await status.donePromise;
    expect(environment.seasonActual).toBe(originalSeason);
    expect(status.done).toBeTrue();
  });

  it('ignores a cached season and does not write the server response to localStorage', async () => {
    TestBed.overrideProvider(CacheService, { useFactory: () => {
      const cache = new CacheService();
      cache.getCache().set('actualSeason', originalSeason);
      return cache;
    } });
    const write = spyOn(Storage.prototype, 'setItem');
    const season = { id: 9, name: 'Temporada 9', number: 9 };
    start().flush(season);
    await status.donePromise;
    jasmine.clock().tick(1000);
    expect(environment.seasonActual).toEqual(season);
    expect(write).not.toHaveBeenCalled();
  });
});
