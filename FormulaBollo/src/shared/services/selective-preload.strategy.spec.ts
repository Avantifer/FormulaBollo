import { of } from 'rxjs';
import { routes } from '../../app/app.routes';
import { SelectivePreloadStrategy } from './selective-preload.strategy';

describe('SelectivePreloadStrategy', () => {
  const strategy = new SelectivePreloadStrategy();
  let idle: jasmine.Spy;
  let idleCallback: IdleRequestCallback;
  let connection: { saveData?: boolean; effectiveType?: string } | undefined;
  const connectionDescriptor = Object.getOwnPropertyDescriptor(navigator, 'connection');

  beforeEach(() => {
    jasmine.clock().install();
    spyOnProperty(document, 'readyState', 'get').and.returnValue('loading');
    idle = spyOn(window, 'requestIdleCallback').and.callFake(callback => {
      idleCallback = callback;
      return 42;
    });
    connection = undefined;
    Object.defineProperty(navigator, 'connection', { configurable: true, get: () => connection });
  });

  afterEach(() => {
    if (connectionDescriptor) Object.defineProperty(navigator, 'connection', connectionDescriptor);
    else Reflect.deleteProperty(navigator, 'connection');
    jasmine.clock().uninstall();
  });

  it('waits for window load and then idle before loading marked routes', () => {
    const load = jasmine.createSpy('load').and.returnValue(of('loaded'));
    const next = jasmine.createSpy('next');
    strategy.preload({ data: { preload: true } }, load).subscribe(next);
    expect(load).not.toHaveBeenCalled();
    expect(idle).not.toHaveBeenCalled();
    window.dispatchEvent(new Event('load'));
    expect(idle).toHaveBeenCalledTimes(1);
    expect(load).not.toHaveBeenCalled();
    idleCallback({} as IdleDeadline);
    expect(load).toHaveBeenCalledTimes(1);
    expect(next).toHaveBeenCalledOnceWith('loaded');
    window.dispatchEvent(new Event('load'));
    expect(load).toHaveBeenCalledTimes(1);
  });

  it('schedules idle immediately when the document is already complete', () => {
    (Object.getOwnPropertyDescriptor(document, 'readyState')!.get as jasmine.Spy).and.returnValue('complete');
    const load = jasmine.createSpy('load').and.returnValue(of('loaded'));
    strategy.preload({ data: { preload: true } }, load).subscribe();
    expect(idle).toHaveBeenCalledTimes(1);
    expect(load).not.toHaveBeenCalled();
    idleCallback({} as IdleDeadline);
    expect(load).toHaveBeenCalledTimes(1);
  });

  it('uses a timer after load when requestIdleCallback is unavailable', () => {
    Object.defineProperty(window, 'requestIdleCallback', { configurable: true, writable: true, value: undefined });
    const load = jasmine.createSpy('load').and.returnValue(of('loaded'));
    strategy.preload({ data: { preload: true } }, load).subscribe();
    jasmine.clock().tick(1000);
    expect(load).not.toHaveBeenCalled();
    window.dispatchEvent(new Event('load'));
    expect(load).not.toHaveBeenCalled();
    jasmine.clock().tick(1000);
    expect(load).toHaveBeenCalledTimes(1);
  });

  for (const network of [{ saveData: true }, { effectiveType: '2g' }, { effectiveType: 'slow-2g' }]) {
    it(`skips constrained connections ${JSON.stringify(network)}`, () => {
      connection = network;
      const load = jasmine.createSpy('load').and.returnValue(of('loaded'));
      const next = jasmine.createSpy('next');
      strategy.preload({ data: { preload: true } }, load).subscribe(next);
      window.dispatchEvent(new Event('load'));
      expect(load).not.toHaveBeenCalled();
      expect(idle).not.toHaveBeenCalled();
      expect(next).toHaveBeenCalledOnceWith(null);
    });
  }

  it('rechecks the connection before downloading', () => {
    const load = jasmine.createSpy('load').and.returnValue(of('loaded'));
    strategy.preload({ data: { preload: true } }, load).subscribe();
    window.dispatchEvent(new Event('load'));
    connection = { saveData: true };
    // The old immediate strategy has no idle callback at all.
    if (idle.calls.any()) idleCallback({} as IdleDeadline);
    expect(load).not.toHaveBeenCalled();
  });

  it('removes its load listener when unsubscribed before load', () => {
    const load = jasmine.createSpy('load').and.returnValue(of('loaded'));
    const subscription = strategy.preload({ data: { preload: true } }, load).subscribe();
    subscription.unsubscribe();
    window.dispatchEvent(new Event('load'));
    expect(idle).not.toHaveBeenCalled();
    expect(load).not.toHaveBeenCalled();
  });

  it('cancels a scheduled idle callback on unsubscribe', () => {
    const cancel = spyOn(window, 'cancelIdleCallback');
    const load = jasmine.createSpy('load').and.returnValue(of('loaded'));
    const subscription = strategy.preload({ data: { preload: true } }, load).subscribe();
    window.dispatchEvent(new Event('load'));
    subscription.unsubscribe();
    expect(cancel).toHaveBeenCalledWith(42);
    expect(load).not.toHaveBeenCalled();
  });

  it('skips routes without an explicit true flag', () => {
    const load = jasmine.createSpy('load');
    for (const route of [{}, { data: {} }, { data: { preload: false } }, { data: { preload: 'true' } }]) {
      const next = jasmine.createSpy('next');
      strategy.preload(route, load).subscribe(next);
      expect(next).toHaveBeenCalledWith(null);
    }
    expect(load).not.toHaveBeenCalled();
  });

  it('does not preload the statistics route', () => {
    const route = routes.find(route => route.path === 'statistics')!;
    const load = jasmine.createSpy('load').and.returnValue(of('loaded'));
    const next = jasmine.createSpy('next');
    strategy.preload(route, load).subscribe(next);
    window.dispatchEvent(new Event('load'));
    if (idle.calls.any()) idleCallback({} as IdleDeadline);
    expect(load).not.toHaveBeenCalled();
    expect(next).toHaveBeenCalledOnceWith(null);
  });

  it('marks exactly the seven common public routes', () => {
    expect(routes.filter(route => route.data?.['preload'] === true).map(route => route.path).sort()).toEqual([
      'drivers', 'drivers/:name', 'results', 'results/:name/:season', 'statute', 'teams', 'teams/:name'
    ]);
    const privateRoutes = routes.filter(route => route.path?.startsWith('admin') || route.path?.startsWith('fantasy'));
    for (const route of privateRoutes) {
      expect(route.data?.['preload']).toBeUndefined();
      for (const child of route.children ?? []) expect(child.data?.['preload']).toBeUndefined();
    }
  });
});
