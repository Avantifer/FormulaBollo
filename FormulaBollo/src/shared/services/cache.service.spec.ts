import { TestBed } from '@angular/core/testing';
import { forkJoin, lastValueFrom, of, Subject, throwError } from 'rxjs';
import { provideHttpClient, withXhr } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { DriverApiService } from './api/driver-api.service';
import { CacheService } from './cache.service';
import { ConfigurationApiService } from './api/configuration-api.service';
import { AuthJWTService } from './authJWT.service';
import { MessageInfoService } from './toastInfo.service';

describe('Public API cache', () => {
  let cache: CacheService;
  let drivers: DriverApiService;
  let http: HttpTestingController;

  beforeEach(() => {
    jasmine.clock().install();
    localStorage.removeItem('apiCache');
    TestBed.configureTestingModule({ providers: [
      provideHttpClient(withXhr()), provideHttpClientTesting(),
      { provide: MessageInfoService, useValue: { showInfo: () => {} } }
    ] });
    cache = TestBed.inject(CacheService);
    drivers = TestBed.inject(DriverApiService);
    http = TestBed.inject(HttpTestingController);
  });
  afterEach(() => { http.verify(); cache.clearCache(); localStorage.clear(); jasmine.clock().uninstall(); });

  it('cancels obsolete publication requests and retries, survives refresh errors and stops on unsubscribe', () => {
    spyOn(console, 'error');
    cache.updateVersion(29);
    const next = jasmine.createSpy('visible data');
    const error = jasmine.createSpy('first-load error');
    const subscription = cache.refreshOnPublish(() => drivers.getAllDrivers(3)).subscribe({ next, error });
    const initial = [{ id: 1, name: 'Initial' }];
    http.expectOne(request => request.url.endsWith('/drivers/all')).flush(initial);
    expect(next).toHaveBeenCalledOnceWith(initial);

    cache.updateVersion(30);
    const obsolete = http.expectOne(request => request.url.endsWith('/drivers/all'));
    cache.updateVersion(31);
    expect(obsolete.cancelled).toBeTrue();
    const current = [{ id: 1, name: 'Published' }];
    http.expectOne(request => request.url.endsWith('/drivers/all')).flush(current);
    expect(next.calls.allArgs()).toEqual([[initial], [current]]);

    cache.updateVersion(32);
    http.expectOne(request => request.url.endsWith('/drivers/all')).flush('offline', { status: 503, statusText: 'Unavailable' });
    expect(next.calls.allArgs()).toEqual([[initial], [current]]);
    expect(error).not.toHaveBeenCalled();
    cache.updateVersion(33);
    http.expectOne(request => request.url.endsWith('/drivers/all')).flush(initial);
    expect(next.calls.allArgs()).toEqual([[initial], [current], [initial]]);
    jasmine.clock().tick(14000);
    http.expectNone(() => true);

    cache.updateVersion(34);
    const pending = http.expectOne(request => request.url.endsWith('/drivers/all'));
    subscription.unsubscribe();
    expect(pending.cancelled).toBeTrue();
    cache.updateVersion(35);
    http.expectNone(() => true);
  });

  for (const publicationWhileLoading of [false, true]) {
    it('delivers a first-load error to the existing view handler, publication while loading: ' + publicationWhileLoading, () => {
      cache.updateVersion(29);
      const next = jasmine.createSpy('visible data');
      const error = jasmine.createSpy('first-load error');
      cache.refreshOnPublish(() => drivers.getAllDrivers(3)).subscribe({ next, error });
      let request = http.expectOne(request => request.url.endsWith('/drivers/all'));
      if (publicationWhileLoading) {
        cache.updateVersion(30);
        expect(request.cancelled).toBeTrue();
        request = http.expectOne(request => request.url.endsWith('/drivers/all'));
      }
      request.flush('offline', { status: 503, statusText: 'Unavailable' });
      expect(next).not.toHaveBeenCalled();
      expect(error).toHaveBeenCalledOnceWith(jasmine.objectContaining({ status: 503 }));
      jasmine.clock().tick(14000);
      http.expectNone(() => true);
    });
  }

  it('logs a refresh error and keeps the old value until a successful retry after 2 seconds', () => {
    cache.updateVersion(1);
    const logged = spyOn(console, 'error');
    const next = jasmine.createSpy('next');
    const subscription = cache.refreshOnPublish(() => drivers.getAllDrivers(3)).subscribe(next);
    http.expectOne(r => r.url.endsWith('/drivers/all')).flush([{ id: 1 }]);
    cache.updateVersion(2);
    http.expectOne(r => r.url.endsWith('/drivers/all')).flush('offline', { status: 503, statusText: 'Unavailable' });
    expect(logged).toHaveBeenCalledWith(jasmine.objectContaining({ status: 503 }));
    expect(next).toHaveBeenCalledTimes(1);
    jasmine.clock().tick(1999);
    http.expectNone(() => true);
    jasmine.clock().tick(1);
    http.expectOne(r => r.url.endsWith('/drivers/all')).flush([{ id: 2 }]);
    expect(next).toHaveBeenCalledWith([{ id: 2 }]);
    subscription.unsubscribe();
  });

  it('exhausts exactly three increasing retries and still refreshes on a later publication', () => {
    cache.updateVersion(1);
    spyOn(console, 'error');
    const next = jasmine.createSpy('next');
    const request = jasmine.createSpy('request').and.returnValue(of('old'));
    const subscription = cache.refreshOnPublish(request).subscribe(next);
    request.and.returnValue(throwError(() => new Error('offline')));
    cache.updateVersion(2);
    for (const [index, delay] of [2000, 4000, 8000].entries()) {
      jasmine.clock().tick(delay - 1);
      expect(request).toHaveBeenCalledTimes(index + 2);
      jasmine.clock().tick(1);
      expect(request).toHaveBeenCalledTimes(index + 3);
    }
    expect(cache.dataStale()).toBeTrue();
    jasmine.clock().tick(30000);
    expect(request).toHaveBeenCalledTimes(5);
    request.and.returnValue(of('new'));
    cache.updateVersion(3);
    expect(next.calls.allArgs()).toEqual([['old'], ['new']]);
    expect(cache.dataStale()).toBeFalse();
    subscription.unsubscribe();
  });

  it('keeps stale state until every failed live view succeeds or unsubscribes', () => {
    cache.updateVersion(1);
    spyOn(console, 'error');
    const request = jasmine.createSpy('request').and.returnValue(of('old'));
    const views = cache.refreshOnPublish(request);
    const first = views.subscribe();
    const second = views.subscribe();
    request.and.returnValue(throwError(() => new Error('offline')));
    cache.updateVersion(2);
    jasmine.clock().tick(14000);
    expect(cache.dataStale()).toBeTrue();
    request.and.returnValues(of('fresh'), throwError(() => new Error('still offline')));
    cache.retryRefresh();
    expect(cache.dataStale()).toBeTrue();
    first.unsubscribe();
    expect(cache.dataStale()).toBeTrue();
    second.unsubscribe();
    expect(cache.dataStale()).toBeFalse();
    jasmine.clock().tick(30000);
    expect(request).toHaveBeenCalledTimes(12);
  });

  it('cancels a pending retry when the live view is unsubscribed', () => {
    cache.updateVersion(1);
    spyOn(console, 'error');
    const request = jasmine.createSpy('request').and.returnValue(of('old'));
    const subscription = cache.refreshOnPublish(request).subscribe();
    request.and.returnValue(throwError(() => new Error('offline')));
    cache.updateVersion(2);
    subscription.unsubscribe();
    jasmine.clock().tick(14000);
    expect(request).toHaveBeenCalledTimes(2);
  });

  it('still completes API requests used by forkJoin and lastValueFrom', async () => {
    cache.updateVersion(29);
    const completed = lastValueFrom(forkJoin({ first: drivers.getAllDrivers(3), second: drivers.getAllDrivers(2) }));
    const first = [{ id: 1 }];
    const second = [{ id: 2 }];
    http.expectOne(request => request.url.endsWith('/drivers/all') && request.params.get('season') === '3').flush(first);
    http.expectOne(request => request.url.endsWith('/drivers/all') && request.params.get('season') === '2').flush(second);
    expect(await completed).toEqual(jasmine.objectContaining({ first, second }));
  });

  it('keeps API data in memory when storage quota is exceeded', () => {
    localStorage.setItem('apiCache', 'stale');
    spyOn(localStorage, 'setItem').and.throwError(new DOMException('Full', 'QuotaExceededError'));
    const next = jasmine.createSpy('next');
    const error = jasmine.createSpy('error');
    const data = { id: 1 };
    cache.getOrLoad('drivers', () => of(data)).subscribe({ next, error });
    expect(next).toHaveBeenCalledWith(data);
    expect(() => jasmine.clock().tick(300)).not.toThrow();
    expect(error).not.toHaveBeenCalled();
    expect(cache.getCache().get('drivers')).toBe(data);
    expect(localStorage.getItem('apiCache')).toBeNull();
  });

  it('persists several responses with a single deferred write', () => {
    cache.updateVersion(1);
    const setItem = spyOn(localStorage, 'setItem').and.callThrough();
    cache.getOrLoad('first', () => of(1)).subscribe();
    jasmine.clock().tick(100);
    cache.getOrLoad('second', () => of(2)).subscribe();
    jasmine.clock().tick(199);
    expect(setItem).not.toHaveBeenCalled();
    jasmine.clock().tick(1);
    expect(setItem).toHaveBeenCalledTimes(1);
    expect(JSON.parse(localStorage.getItem('apiCache')!)).toEqual({ schema: 3, version: 1, entries: [['first', 1], ['second', 2]] });
  });

  it('cancels a pending write when cleared and can schedule another', () => {
    const setItem = spyOn(localStorage, 'setItem').and.callThrough();
    cache.getOrLoad('old', () => of(1)).subscribe();
    cache.clearCache();
    jasmine.clock().tick(300);
    expect(setItem).not.toHaveBeenCalled();
    expect(localStorage.getItem('apiCache')).toBeNull();
    cache.getOrLoad('new', () => of(2)).subscribe();
    jasmine.clock().tick(300);
    expect(setItem).toHaveBeenCalledTimes(1);
  });

  it('removes persisted data when serialized cache is too large', () => {
    localStorage.setItem('apiCache', 'stale');
    const setItem = spyOn(localStorage, 'setItem');
    const huge = 'x'.repeat(2_000_001);
    cache.getOrLoad('huge', () => of(huge)).subscribe();
    jasmine.clock().tick(300);
    expect(setItem).not.toHaveBeenCalled();
    expect(localStorage.getItem('apiCache')).toBeNull();
    expect(cache.getCache().get('huge')).toBe(huge);
  });

  it('does not throw when serialization or storage removal fails', () => {
    const circular: any = {};
    circular.self = circular;
    cache.getCache().set('circular', circular);
    spyOn(localStorage, 'removeItem').and.throwError('Storage unavailable');
    expect(() => cache.saveCache()).not.toThrow();
    expect(() => jasmine.clock().tick(300)).not.toThrow();
    expect(cache.getCache().get('circular')).toBe(circular);
  });

  it('discards legacy private entries before logout and persists only newly loaded public data', () => {
    localStorage.setItem('apiCache', JSON.stringify([
      ['fantasyElection-authenticated-1-2', 'private'],
      ['fantasyElection-authenticated-2-3', 'private'],
      ['allDrivers-1', 'old public']
    ]));
    cache = new CacheService();
    expect(cache.getCache().size).toBe(0);
    expect(localStorage.getItem('apiCache')).toBeNull();
    cache.updateVersion(1);
    cache.getOrLoad('allDrivers-1', () => of('public')).subscribe();
    TestBed.inject(AuthJWTService).logOut();
    jasmine.clock().tick(300);
    expect(Array.from(cache.getCache().entries())).toEqual([['allDrivers-1', 'public']]);
    expect(JSON.parse(localStorage.getItem('apiCache')!)).toEqual({ schema: 3, version: 1, entries: [['allDrivers-1', 'public']] });
  });

  it('separates full lists, pages and sizes', () => {
    const firstPage = jasmine.createSpy('first page');
    const fullList = jasmine.createSpy('full list');
    const secondPage = jasmine.createSpy('second page');
    const largerPage = jasmine.createSpy('larger page');
    const firstPayload = [{ id: 1 }];
    const fullPayload = [{ id: 2 }];
    const secondPayload = [{ id: 3 }];
    const largerPayload = [{ id: 4 }];
    drivers.getAllDrivers(1, 0, 10).subscribe(firstPage);
    http.expectOne(r => r.params.get('size') === '10').flush(firstPayload);
    drivers.getAllDrivers(1).subscribe(fullList);
    http.expectOne(r => !r.params.has('size')).flush(fullPayload);
    drivers.getAllDrivers(1, 1, 10).subscribe(secondPage);
    http.expectOne(r => r.params.get('page') === '1').flush(secondPayload);
    drivers.getAllDrivers(1, 0, 20).subscribe(largerPage);
    http.expectOne(r => r.params.get('size') === '20').flush(largerPayload);
    expect(firstPage).toHaveBeenCalledOnceWith(firstPayload);
    expect(fullList).toHaveBeenCalledOnceWith(fullPayload);
    expect(secondPage).toHaveBeenCalledOnceWith(secondPayload);
    expect(largerPage).toHaveBeenCalledOnceWith(largerPayload);
  });

  it('shares twenty concurrent selector requests', () => {
    let received = 0;
    for (let i = 0; i < 20; i++) drivers.getAllDrivers(1).subscribe(() => received++);
    http.expectOne(r => r.url.endsWith('/drivers/all')).flush([]);
    expect(received).toBe(20);
  });

  it('separates configuration requests by season', () => {
    const api = TestBed.inject(ConfigurationApiService);
    const firstSeason = jasmine.createSpy('first season');
    const secondSeason = jasmine.createSpy('second season');
    const allSeasons = jasmine.createSpy('all seasons');
    const firstPayload = [{ id: 1 }];
    const secondPayload = [{ id: 2 }];
    const allPayload = [{ id: 3 }];
    api.getAllConfigurations(1).subscribe(firstSeason);
    http.expectOne(r => r.params.get('season') === '1').flush(firstPayload);
    api.getAllConfigurations(2).subscribe(secondSeason);
    http.expectOne(r => r.params.get('season') === '2').flush(secondPayload);
    api.getAllConfigurations().subscribe(allSeasons);
    http.expectOne(r => !r.params.has('season')).flush(allPayload);
    expect(firstSeason).toHaveBeenCalledOnceWith(firstPayload);
    expect(secondSeason).toHaveBeenCalledOnceWith(secondPayload);
    expect(allSeasons).toHaveBeenCalledOnceWith(allPayload);
  });

  it('allows retry after a shared request fails', () => {
    const error = jasmine.createSpy('error');
    const received = jasmine.createSpy('received');
    const payload = [{ id: 1 }];
    drivers.getAllDrivers(1).subscribe({ error });
    http.expectOne(r => r.url.endsWith('/drivers/all')).flush('', { status: 500, statusText: 'Error' });
    expect(error).toHaveBeenCalledOnceWith(jasmine.objectContaining({ status: 500 }));
    drivers.getAllDrivers(1).subscribe(received);
    http.expectOne(r => r.url.endsWith('/drivers/all')).flush(payload);
    expect(received).toHaveBeenCalledOnceWith(payload);
  });

  it('invalidates every entry in memory and storage without removing the session', () => {
    localStorage.setItem('auth', 'session');
    cache.getCache().set('PenaltiesTotalPerRace-12', [1]);
    cache.getCache().set('allDrivers-1', [1]);
    cache.saveCache();
    const activeMap = cache.getCache();
    cache.clearCache();
    expect(activeMap.size).toBe(0);
    expect(localStorage.getItem('apiCache')).toBeNull();
    expect(localStorage.getItem('auth')).toBe('session');
  });

  it('does not repopulate an invalidated cache with an older response', () => {
    drivers.getAllDrivers(1).subscribe();
    cache.clearCache();
    http.expectOne(r => r.url.endsWith('/drivers/all')).flush([{ id: 1 }]);
    expect(cache.getCache().size).toBe(0);
  });

  it('retains the active map when a component loads persisted cache again', () => {
    const activeMap = cache.getCache();
    cache.saveCache();
    expect(cache.loadCache()).toBe(activeMap);
    cache.clearCache();
    expect(cache.loadCache().size).toBe(0);
  });

  it('recovers from malformed persisted cache', () => {
    localStorage.setItem('apiCache', 'invalid json');
    expect(new CacheService().getCache().size).toBe(0);
    expect(localStorage.getItem('apiCache')).toBeNull();
  });
});

describe('Cache version regressions', () => {
  const instances: CacheService[] = [];

  function createCache(): CacheService {
    const cache = new CacheService();
    instances.push(cache);
    return cache;
  }

  function persist(version: number, key: string, value: string): CacheService {
    const cache = createCache();
    cache.updateVersion(version);
    cache.getOrLoad(key, () => of(value)).subscribe();
    jasmine.clock().tick(300);
    return cache;
  }

  beforeEach(() => {
    jasmine.clock().install();
    localStorage.clear();
  });

  afterEach(() => {
    instances.splice(0).forEach(cache => cache.clearCache());
    localStorage.clear();
    jasmine.clock().uninstall();
  });

  it('A: does not reload either entry persisted by a tab still holding version 30 after another tab advances to 31', () => {
    const tabA = persist(30, 'old-entry', 'version 30');
    const tabB = createCache();
    tabB.updateVersion(30);
    tabA.updateVersion(31);
    tabB.getOrLoad('late-entry', () => of('loaded by version 30 tab')).subscribe();
    jasmine.clock().tick(300);
    expect(JSON.parse(localStorage.getItem('apiCache')!).version).toBe(30);

    const reload = createCache();
    reload.updateVersion(31);
    const oldRequest = jasmine.createSpy('oldRequest').and.returnValue(of('fresh old-entry'));
    const lateRequest = jasmine.createSpy('lateRequest').and.returnValue(of('fresh late-entry'));
    const oldValue = jasmine.createSpy('oldValue');
    const lateValue = jasmine.createSpy('lateValue');
    reload.getOrLoad('old-entry', oldRequest).subscribe(oldValue);
    reload.getOrLoad('late-entry', lateRequest).subscribe(lateValue);

    expect(oldRequest).toHaveBeenCalledTimes(1);
    expect(lateRequest).toHaveBeenCalledTimes(1);
    expect(oldValue).toHaveBeenCalledOnceWith('fresh old-entry');
    expect(lateValue).toHaveBeenCalledOnceWith('fresh late-entry');
  });

  it('B: waits for a different version and emits the fresh response instead of the persisted hit while requesting misses immediately', () => {
    persist(29, 'entry', 'stale');
    const reload = createCache();
    const request = jasmine.createSpy('request').and.returnValue(of('fresh'));
    const next = jasmine.createSpy('next');
    reload.getOrLoad('entry', request).subscribe(next);
    const missingRequest = jasmine.createSpy('missingRequest').and.returnValue(of('uncached'));
    const missingValue = jasmine.createSpy('missingValue');
    reload.getOrLoad('missing', missingRequest).subscribe(missingValue);

    expect(missingRequest).toHaveBeenCalledTimes(1);
    expect(missingValue).toHaveBeenCalledOnceWith('uncached');
    expect(next).not.toHaveBeenCalled();
    expect(request).not.toHaveBeenCalled();
    reload.updateVersion(30);

    expect(request).toHaveBeenCalledTimes(1);
    expect(next).toHaveBeenCalledOnceWith('fresh');
    expect(next).not.toHaveBeenCalledWith('stale');
  });

  it('B: waits for the same version before emitting the persisted hit without making a request', () => {
    persist(29, 'entry', 'cached');
    const reload = createCache();
    const request = jasmine.createSpy('request').and.returnValue(of('fresh'));
    const next = jasmine.createSpy('next');
    reload.getOrLoad('entry', request).subscribe(next);
    jasmine.clock().tick(500);

    expect(next).not.toHaveBeenCalled();
    expect(request).not.toHaveBeenCalled();
    reload.updateVersion(29);

    expect(next).toHaveBeenCalledOnceWith('cached');
    expect(request).not.toHaveBeenCalled();
  });

  it('C: emits a persisted hit at 3000 ms and nothing earlier when the server version never arrives', () => {
    persist(29, 'entry', 'cached');
    const reload = createCache();
    const request = jasmine.createSpy('request').and.returnValue(of('fresh'));
    const next = jasmine.createSpy('next');
    reload.getOrLoad('entry', request).subscribe(next);

    expect(next).not.toHaveBeenCalled();
    jasmine.clock().tick(2999);
    expect(next).not.toHaveBeenCalled();
    expect(request).not.toHaveBeenCalled();
    jasmine.clock().tick(1);

    expect(next).toHaveBeenCalledOnceWith('cached');
    expect(request).not.toHaveBeenCalled();
  });

  for (const stored of [
    '', 'null',
    JSON.stringify({ version: 29, entries: [['entry', 'stale']] }),
    JSON.stringify({ schema: 1, version: 29, entries: [['entry', 'stale']] }),
    JSON.stringify({ schema: 2, version: 29, entries: [['entry', 'stale']] }),
    JSON.stringify({ schema: 4, version: 29, entries: [['entry', 'stale']] }),
    JSON.stringify({ schema: 3, entries: [['entry', 'stale']] }),
    JSON.stringify({ schema: 3, version: null, entries: [['entry', 'stale']] }),
    JSON.stringify({ schema: 3, version: '29', entries: [['entry', 'stale']] }),
    JSON.stringify({ schema: 3, version: -1, entries: [['entry', 'stale']] }),
    JSON.stringify({ schema: 3, version: 29, entries: {} }),
    JSON.stringify({ schema: 3, version: 29, entries: [['entry']] })
  ]) {
    it('discards an invalid persisted envelope: ' + stored, () => {
      localStorage.setItem('apiCache', stored);
      const reload = createCache();
      const request = jasmine.createSpy('request').and.returnValue(of('fresh'));
      const next = jasmine.createSpy('next');
      expect(localStorage.getItem('apiCache')).toBeNull();
      reload.getOrLoad('entry', request).subscribe(next);
      expect(request).toHaveBeenCalledTimes(1);
      expect(next).toHaveBeenCalledOnceWith('fresh');
    });
  }

  it('gives each waiting subscriber its own 3000 ms timeout', () => {
    persist(29, 'entry', 'cached');
    const reload = createCache();
    const request = jasmine.createSpy('request').and.returnValue(of('fresh'));
    const first = jasmine.createSpy('first');
    const second = jasmine.createSpy('second');
    const hit = reload.getOrLoad('entry', request);
    hit.subscribe(first);
    jasmine.clock().tick(2000);
    hit.subscribe(second);
    jasmine.clock().tick(1000);
    expect(first).toHaveBeenCalledOnceWith('cached');
    expect(second).not.toHaveBeenCalled();
    jasmine.clock().tick(1999);
    expect(second).not.toHaveBeenCalled();
    jasmine.clock().tick(1);
    expect(second).toHaveBeenCalledOnceWith('cached');
    expect(request).not.toHaveBeenCalled();
  });

  it('shares the fresh request when version validation clears several waiting hits', () => {
    persist(29, 'entry', 'cached');
    const reload = createCache();
    const response = new Subject<string>();
    const request = jasmine.createSpy('request').and.returnValue(response);
    const first = jasmine.createSpy('first');
    const second = jasmine.createSpy('second');
    reload.getOrLoad('entry', request).subscribe(first);
    reload.getOrLoad('entry', request).subscribe(second);
    reload.updateVersion(30);
    expect(request).toHaveBeenCalledTimes(1);
    response.next('fresh');
    response.complete();
    expect(first).toHaveBeenCalledOnceWith('fresh');
    expect(second).toHaveBeenCalledOnceWith('fresh');
    const later = jasmine.createSpy('later');
    reload.getOrLoad('entry', request).subscribe(later);
    expect(later).toHaveBeenCalledOnceWith('fresh');
    expect(request).toHaveBeenCalledTimes(1);
  });

  it('rechecks the map after timeout and does not load for an unsubscribed waiting hit', () => {
    persist(29, 'entry', 'cached');
    const reload = createCache();
    const request = jasmine.createSpy('request').and.returnValue(of('fresh'));
    const next = jasmine.createSpy('next');
    const cancelled = jasmine.createSpy('cancelled');
    reload.getOrLoad('entry', request).subscribe(next);
    const subscription = reload.getOrLoad('entry', request).subscribe(cancelled);
    subscription.unsubscribe();
    reload.clearCache();
    jasmine.clock().tick(3000);
    expect(request).toHaveBeenCalledTimes(1);
    expect(next).toHaveBeenCalledOnceWith('fresh');
    expect(cancelled).not.toHaveBeenCalled();
  });
});
