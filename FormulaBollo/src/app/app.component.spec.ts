import { ComponentFixture, TestBed } from '@angular/core/testing';
import { of, Subject, throwError } from 'rxjs';
import { AppComponent } from './app.component';
import { CacheService } from '../shared/services/cache.service';
import { CacheApiService } from '../shared/services/api/cache-api.service';
import { WebSocketService } from '../shared/services/websocket.service';
import { provideComponentTesting } from '../testing/component-test-providers';
import { HttpTestingController } from '@angular/common/http/testing';
import { MessageService } from 'primeng/api';
import { UtilsService } from '../shared/services/utils.service';
import { environment } from '../environments/environment';
import { MessageInfoService } from '../shared/services/toastInfo.service';

describe('Toast de-duplication', () => {
  it('renders identical errors once while keeping a different error visible', () => {
    TestBed.configureTestingModule({ providers: [
      ...provideComponentTesting(),
      { provide: CacheApiService, useValue: { getCache: () => of(1) } },
      { provide: WebSocketService, useValue: {
        connected$: new Subject<void>(), getMessages: () => new Subject<number>(), closeConnection: () => {}
      } }
    ] });
    spyOn(console, 'log');
    const fixture = TestBed.createComponent(AppComponent);
    const messages = TestBed.inject(MessageInfoService);
    const details = () => Array.from(
      (fixture.nativeElement as HTMLElement).querySelectorAll('p-toast .p-toast-detail'),
      element => element.textContent?.trim()
    );
    try {
      fixture.detectChanges();
      messages.showError('No se pudieron cargar las temporadas', new Error('first'));
      messages.showError('No se pudieron cargar las temporadas', new Error('second'));
      fixture.detectChanges();
      expect(details()).toEqual(['No se pudieron cargar las temporadas']);

      messages.showError('No se pudieron cargar los pilotos', new Error('third'));
      fixture.detectChanges();
      expect(details()).toEqual([
        'No se pudieron cargar las temporadas', 'No se pudieron cargar los pilotos'
      ]);
    } finally {
      fixture.destroy();
      TestBed.inject(CacheService).clearCache();
    }
  });
});

describe('Season confirmation recovery', () => {
  it('retries from the warning, prevents overlapping requests and clears the warning on confirmation', () => {
    TestBed.configureTestingModule({ providers: [
      ...provideComponentTesting(),
      { provide: CacheApiService, useValue: { getCache: () => of(1) } },
      { provide: WebSocketService, useValue: {
        connected$: new Subject<void>(), getMessages: () => new Subject<number>(), closeConnection: () => {}
      } }
    ] });
    const originalSeason = environment.seasonActual;
    const fixture = TestBed.createComponent(AppComponent);
    const http = TestBed.inject(HttpTestingController);
    const url = `${environment.apiUrl}/seasons/actual`;
    try {
      fixture.componentInstance.seasonBootstrap.load().subscribe();
      fixture.detectChanges();
      expect(fixture.nativeElement.querySelector('[aria-label="Estado de la temporada"]')).toBeNull();
      http.expectOne(url).flush(null);
      fixture.detectChanges();
      const retry = () => fixture.nativeElement.querySelector('[aria-label="Estado de la temporada"] button') as HTMLButtonElement;
      retry().click();
      fixture.detectChanges();
      expect(retry().disabled).toBeTrue();
      fixture.componentInstance.retrySeason();
      http.expectOne(url).flush(null, { status: 503, statusText: 'Unavailable' });
      http.expectOne(url).flush(null, { status: 503, statusText: 'Unavailable' });
      fixture.detectChanges();
      expect(retry().disabled).toBeFalse();
      retry().click();
      const season = { id: 8, number: 8, name: 'Temporada 8' };
      http.expectOne(url).flush(season);
      fixture.detectChanges();
      expect(environment.seasonActual).toEqual(season);
      expect(retry()).toBeNull();
      http.verify();
    } finally {
      fixture.destroy();
      environment.seasonActual = originalSeason;
      localStorage.clear();
      TestBed.inject(CacheService).clearCache();
    }
  });
});

describe('Cache version synchronization', () => {
  it('shows exhausted refreshes in a banner and retries live views without changing version', () => {
    jasmine.clock().install();
    spyOn(console, 'error');
    TestBed.configureTestingModule({ providers: [
      ...provideComponentTesting(),
      { provide: CacheApiService, useValue: { getCache: () => of(1) } },
      { provide: WebSocketService, useValue: {
        connected$: new Subject<void>(), getMessages: () => new Subject<number>(), closeConnection: () => {}
      } }
    ] });
    const cache = TestBed.inject(CacheService);
    cache.updateVersion(1);
    const request = jasmine.createSpy('live request').and.returnValue(of('old'));
    const next = jasmine.createSpy('next');
    const subscription = cache.refreshOnPublish(request).subscribe(next);
    const fixture = TestBed.createComponent(AppComponent);
    try {
      fixture.detectChanges();
      expect(fixture.nativeElement.querySelector('[aria-label="Estado de los datos"]')).toBeNull();
      request.and.returnValue(throwError(() => new Error('offline')));
      cache.updateVersion(2);
      jasmine.clock().tick(14000);
      fixture.detectChanges();
      const banner: HTMLElement | null = fixture.nativeElement.querySelector('[aria-label="Estado de los datos"]');
      expect(banner?.getAttribute('role')).toBe('status');
      expect(banner?.textContent).toContain('No se han podido actualizar los datos. Pueden estar desactualizados.');
      request.and.returnValue(of('fresh'));
      cache.getCache().set('sentinel', 'keep');
      const update = spyOn(cache, 'updateVersion').and.callThrough();
      const button = banner?.querySelector('button');
      expect(button?.textContent?.trim()).toBe('Reintentar');
      button?.click();
      fixture.detectChanges();
      expect(next).toHaveBeenCalledWith('fresh');
      expect(fixture.nativeElement.querySelector('[aria-label="Estado de los datos"]')).toBeNull();
      expect(update).not.toHaveBeenCalled();
      expect(cache.getCache().get('sentinel')).toBe('keep');
    } finally {
      subscription.unsubscribe();
      fixture.destroy();
      cache.clearCache();
      jasmine.clock().uninstall();
    }
  });

  it('reserves space for routed content before it loads', () => {
    TestBed.configureTestingModule({ providers: provideComponentTesting() });
    const fixture = TestBed.createComponent(AppComponent);
    const main: HTMLElement = fixture.nativeElement.querySelector('main');

    expect(main.classList.contains('min-h-screen')).toBeTrue();
    expect(main.parentElement!.classList.contains('pb-[76px]')).toBeTrue();
    expect(main.parentElement!.classList.contains('md:pb-0')).toBeTrue();
    fixture.destroy();
  });

  it('rechecks existing cache at startup, recovery and visibility, surviving failed checks', () => {
    const connected$ = new Subject<void>();
    const messages$ = new Subject<number>();
    TestBed.configureTestingModule({ providers: [
      ...provideComponentTesting(),
      { provide: WebSocketService, useValue: { connected$, getMessages: () => messages$, closeConnection: () => {} } }
    ] });
    const cache = TestBed.inject(CacheService);
    cache.updateVersion(1);
    cache.getCache().set('PenaltiesTotalPerRace-12', [1]);
    const api = spyOn(TestBed.inject(CacheApiService), 'getCache').and.returnValue(of(2));
    const fixture = TestBed.createComponent(AppComponent);
    fixture.componentInstance.ngOnInit();
    expect(cache.getCache().size).toBe(0);
    cache.getCache().set('entry', [1]);
    api.and.returnValue(throwError(() => 'offline'));
    connected$.next();
    expect(cache.getCache().size).toBe(1);
    api.and.returnValue(of(3));
    spyOnProperty(document, 'visibilityState', 'get').and.returnValue('visible');
    document.dispatchEvent(new Event('visibilitychange'));
    expect(cache.getCache().size).toBe(0);
    cache.getCache().set('entry', [1]);
    messages$.next(4);
    expect(cache.getCache().size).toBe(0);
    fixture.componentInstance.ngOnDestroy();
    const calls = api.calls.count();
    document.dispatchEvent(new Event('visibilitychange'));
    expect(api.calls.count()).toBe(calls);
    localStorage.clear();
  });
});

describe('Cache version failure regression', () => {
  let fixture: ComponentFixture<AppComponent>;
  let seed: CacheService;
  let cache: CacheService;
  let http: HttpTestingController;

  beforeEach(() => {
    jasmine.clock().install();
    TestBed.configureTestingModule({ providers: [
      ...provideComponentTesting(),
      { provide: WebSocketService, useValue: {
        connected$: new Subject<void>(), getMessages: () => new Subject<number>(), closeConnection: () => {}
      } }
    ] });
    seed = new CacheService();
    seed.updateVersion(29);
    seed.getOrLoad('pending', () => of('pending cached value')).subscribe();
    seed.getOrLoad('later', () => of('later cached value')).subscribe();
    jasmine.clock().tick(300);
    cache = TestBed.inject(CacheService);
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(AppComponent);
  });

  afterEach(() => {
    fixture.destroy();
    http.verify();
    cache.clearCache();
    seed.clearCache();
    localStorage.clear();
    jasmine.clock().uninstall();
  });

  it('D: releases pending and later hits immediately on a failed version check without an error toast or handleError', () => {
    const handleError = spyOn(TestBed.inject(UtilsService), 'handleError').and.callThrough();
    const toast = spyOn(TestBed.inject(MessageService), 'add').and.callThrough();
    fixture.detectChanges();
    const request = jasmine.createSpy('request').and.returnValue(of('unexpected fresh value'));
    let phase = 'checking';
    const received: Array<{ value: string; phase: string }> = [];
    cache.getOrLoad<string>('pending', request).subscribe(value => received.push({ value, phase }));
    jasmine.clock().tick(100);
    expect(received).toEqual([]);

    phase = 'failed';
    http.expectOne(r => r.url.endsWith('/cache/current')).flush('offline', { status: 503, statusText: 'Unavailable' });

    expect(received).toEqual([{ value: 'pending cached value', phase: 'failed' }]);
    const later = jasmine.createSpy('later');
    cache.getOrLoad('later', request).subscribe(later);
    expect(later).toHaveBeenCalledOnceWith('later cached value');
    expect(request).not.toHaveBeenCalled();
    expect(handleError).not.toHaveBeenCalled();
    expect(toast).not.toHaveBeenCalledWith(jasmine.objectContaining({ severity: 'error' }));
  });
});
