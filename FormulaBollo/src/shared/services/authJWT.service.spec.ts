import { TestBed } from '@angular/core/testing';
import { CacheService } from './cache.service';
import { AuthJWTService } from './authJWT.service';
import { MessageInfoService } from './toastInfo.service';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { provideRouter, Router } from '@angular/router';
import { authInterceptor, WITH_SESSION } from './auth.interceptor';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { FantasyApiService } from './api/fantasy-api.service';
import { of } from 'rxjs';

export function sessionToken(exp: number): string {
  return `${btoa(JSON.stringify({ alg: 'HS256' }))}.${btoa(JSON.stringify({ userId: 1, sub: 'user', exp }))}.signature`;
}

describe('AuthJWTService session validation', () => {
  beforeEach(() => {
    // Otro spec puede dejar un saveCache() pendiente (temporizador real de 300 ms) que escribe apiCache entre tests.
    localStorage.clear();
    jasmine.clock().install();
    TestBed.configureTestingModule({ providers: [
    provideHttpClient(withInterceptors([authInterceptor])), provideHttpClientTesting(), provideRouter([]),
    { provide: MessageInfoService, useValue: { showInfo: () => {}, showWarn: () => {}, showError: () => {} } }
    ] });
  });
  afterEach(() => { TestBed.inject(HttpTestingController).verify(); TestBed.inject(CacheService).clearCache(); localStorage.clear(); jasmine.clock().uninstall(); });

  for (const method of ['clearSession', 'logOut'] as const) {
    it(`${method} leaves no private Fantasy data persisted and preserves public data`, () => {
      const cache = TestBed.inject(CacheService);
      localStorage.setItem('auth', sessionToken(Date.now() / 1000 + 60));
      localStorage.setItem('device', 'remembered-device');
      cache.updateVersion(1);
      cache.getOrLoad('allDrivers-1', () => of([1])).subscribe();
      const election = jasmine.createSpy('election');
      for (const raceId of [2, 3]) {
        TestBed.inject(FantasyApiService).getFantasyElection(raceId).subscribe(election);
        TestBed.inject(HttpTestingController).expectOne(r => r.url.endsWith('/fantasyElection')).flush({ team: raceId });
        expect(election).toHaveBeenCalledWith({ team: raceId });
      }
      jasmine.clock().tick(300);
      const auth = TestBed.inject(AuthJWTService);
      auth.isUserLogged = true;
      auth[method]();
      if (method === 'logOut') TestBed.inject(HttpTestingController).expectOne(r => r.url.endsWith('/account/logout')).flush('ok');
      expect(localStorage.getItem('auth')).toBeNull();
      expect(localStorage.getItem('device')).toBe('remembered-device');
      expect(auth.isUserLogged).toBeFalse();
      expect(Array.from(cache.getCache().keys())).toEqual(['allDrivers-1']);
      jasmine.clock().tick(300);
      expect(JSON.parse(localStorage.getItem('apiCache')!)).toEqual({ schema: 2, version: 1, entries: [['allDrivers-1', [1]]] });
    });
  }

  for (const status of [200, 0, 401, 500]) {
    it(`clears the session immediately and reports the logout scope for status ${status}`, () => {
      const token = sessionToken(Date.now() / 1000 + 60);
      localStorage.setItem('auth', token);
      const auth = TestBed.inject(AuthJWTService);
      auth.isUserLogged = true;
      const navigate = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
      const messages = TestBed.inject(MessageInfoService);
      const info = spyOn(messages, 'showInfo');
      const warn = spyOn(messages, 'showWarn');
      const error = spyOn(messages, 'showError');
      auth.logOut();
      expect(localStorage.getItem('auth')).toBeNull();
      expect(auth.isUserLogged).toBeFalse();
      expect(info).not.toHaveBeenCalled();
      expect(warn).not.toHaveBeenCalled();
      const request = TestBed.inject(HttpTestingController).expectOne(r => r.url.endsWith('/account/logout'));
      expect(request.request.method).toBe('POST');
      expect(request.request.headers.get('Authorization')).toBe(`Bearer ${token}`);
      expect(request.request.context.get(WITH_SESSION)).toBeFalse();
      if (status === 0) request.error(new ProgressEvent('error'));
      else request.flush('', { status, statusText: status === 200 ? 'OK' : 'Error' });
      expect(localStorage.getItem('auth')).toBeNull();
      expect(auth.isUserLogged).toBeFalse();
      expect(navigate).not.toHaveBeenCalled();
      expect(error).not.toHaveBeenCalled();
      if (status === 200) {
        expect(info).toHaveBeenCalledOnceWith('Has cerrado sesión correctamente');
        expect(warn).not.toHaveBeenCalled();
      } else {
        expect(info).not.toHaveBeenCalled();
        expect(warn).toHaveBeenCalledOnceWith('Solo se ha cerrado la sesión en este navegador. En otros dispositivos puede seguir abierta.');
      }
    });
  }

  it('does not send logout without a stored token and keeps clearSession local', () => {
    const auth = TestBed.inject(AuthJWTService);
    const info = spyOn(TestBed.inject(MessageInfoService), 'showInfo');
    const warn = spyOn(TestBed.inject(MessageInfoService), 'showWarn');
    auth.logOut();
    expect(info).toHaveBeenCalledOnceWith('Has cerrado sesión correctamente');
    expect(warn).not.toHaveBeenCalled();
    localStorage.setItem('auth', 'token');
    auth.clearSession();
    TestBed.inject(HttpTestingController).expectNone(r => r.url.endsWith('/account/logout'));
    expect(localStorage.getItem('auth')).toBeNull();
  });

  it('preserves identity and admin claims for valid tokens', () => {
    const auth = TestBed.inject(AuthJWTService);
    const payload = { userId: '42', sub: 'Peña', admin: true, exp: Date.now() / 1000 + 60 };
    const encoded = btoa(String.fromCharCode(...new TextEncoder().encode(JSON.stringify(payload))));
    const token = `${btoa('{"alg":"HS256"}')}.${encoded}.signature`;
    expect(auth.checkTokenValid(token)).toBeTrue();
    expect(auth.checkAdmin(token)).toBeTrue();
    expect(auth.getIdFromToken(token)).toBe('42');
    expect(auth.getUsernameFromToken(token)).toBe('Peña');
  });

  it('returns empty identity and no admin for invalid tokens', () => {
    const auth = TestBed.inject(AuthJWTService);
    expect(auth.getIdFromToken('invalid')).toBe('');
    expect(auth.getUsernameFromToken('invalid')).toBe('');
    expect(auth.checkAdmin('invalid')).toBeFalse();
    expect(auth.checkAdmin(sessionToken(Date.now() / 1000 + 60))).toBeFalse();
  });

  it('accepts an unexpired session', () => {
    localStorage.setItem('auth', sessionToken(Date.now() / 1000 + 60));
    expect(TestBed.inject(AuthJWTService).isLogged()).toBeTrue();
  });

  for (const token of ['broken', sessionToken(1), sessionToken(NaN),
    sessionToken(Date.now() / 1000 + 60).replace(/^[^.]+/, '!invalid'),
    sessionToken(Date.now() / 1000 + 60).replace(/^[^.]+/, btoa('not json')),
    sessionToken(Date.now() / 1000 + 60).replace(/^[^.]+/, btoa('{"alg":"none"}'))
  ]) {
    it(`clears invalid session ${token.slice(0, 8)}`, () => {
      localStorage.setItem('auth', token);
      expect(TestBed.inject(AuthJWTService).isLogged()).toBeFalse();
      expect(localStorage.getItem('auth')).toBeNull();
      expect(() => TestBed.inject(AuthJWTService).checkAdmin(token)).not.toThrow();
    });
  }
});
