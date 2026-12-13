import { TestBed } from '@angular/core/testing';
import { HttpClient, HttpContext, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Router } from '@angular/router';
import { authInterceptor, WITH_SESSION, withSession } from './auth.interceptor';
import { environment } from '../../environments/environment';
import { provideZonelessChangeDetection } from '@angular/core';
import { provideRouter } from '@angular/router';
import { MessageService } from 'primeng/api';
import { AuthJWTService } from './authJWT.service';
import { provideComponentTesting } from '../../testing/component-test-providers';
import { adminGuard } from '../guards/AdminGuard';
import { loginGuard } from '../guards/LoginGuard';

describe('Opt-in session authorization', () => {
  let client: HttpClient;
  let http: HttpTestingController;
  const url = `${environment.apiUrl}/x`;

  beforeEach(() => {
    localStorage.clear();
    TestBed.configureTestingModule({ providers: [
      provideZonelessChangeDetection(),
      provideHttpClient(withInterceptors([authInterceptor])), provideHttpClientTesting(),
      provideRouter([]), MessageService
    ] });
    client = TestBed.inject(HttpClient);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => { http.verify(); localStorage.clear(); });

  it('creates an independent opt-in context with a false default', () => {
    expect(new HttpContext().get(WITH_SESSION)).toBeFalse();
    const first = withSession();
    expect(first.get(WITH_SESSION)).toBeTrue();
    first.set(WITH_SESSION, false);
    expect(withSession().get(WITH_SESSION)).toBeTrue();
  });

  it('attaches the stored token to a marked API request', () => {
    localStorage.setItem('auth', 'session-token');
    client.get(url, { context: withSession() }).subscribe();
    const request = http.expectOne(url);
    expect(request.request.headers.get('Authorization')).toBe('Bearer session-token');
    request.flush({});
  });

  it('leaves an unmarked API request without Authorization', () => {
    localStorage.setItem('auth', 'session-token');
    client.get(url).subscribe();
    const request = http.expectOne(url);
    expect(request.request.headers.has('Authorization')).toBeFalse();
    request.flush({});
  });

  const api = new URL(environment.apiUrl);
  const differentPort = new URL('/x', api.origin);
  differentPort.port = api.port === '8081' ? '8082' : '8081';
  const lookalike = new URL('/x', api.origin);
  lookalike.hostname = `${api.hostname}.evil.example`;
  for (const foreignUrl of ['https://foreign.example/x', lookalike.href, differentPort.href, '/x']) {
    it(`does not attach the session to a marked request to ${foreignUrl}`, () => {
      localStorage.setItem('auth', 'session-token');
      client.get(foreignUrl, { context: withSession() }).subscribe();
      const request = http.expectOne(foreignUrl);
      expect(request.request.headers.has('Authorization')).toBeFalse();
      request.flush({});
    });
  }

  it('leaves a marked request without Authorization when there is no token', () => {
    client.get(url, { context: withSession() }).subscribe();
    const request = http.expectOne(url);
    expect(request.request.headers.has('Authorization')).toBeFalse();
    request.flush({});
  });

  for (const marked of [false, true]) {
    it(`preserves an explicit recovery header on a ${marked ? 'marked' : 'unmarked'} request`, () => {
      localStorage.setItem('auth', 'session-token');
      const recoveryUrl = `${environment.apiUrl}/account/changePassword`;
      client.post(recoveryUrl, { password: 'new-password' }, {
        ...(marked ? { context: withSession() } : {}),
        headers: { Authorization: 'Bearer recovery-token' }
      }).subscribe();
      const request = http.expectOne(recoveryUrl);
      expect(request.request.headers.getAll('Authorization')).toEqual(['Bearer recovery-token']);
      request.flush({});
    });
  }

  for (const sentToken of ['session-token', null]) {
    for (const replaced of [false, true]) {
      it(`handles a marked 401 sent with ${sentToken}, replacement session: ${replaced}`, () => {
        if (sentToken !== null) localStorage.setItem('auth', sentToken);
        const auth = TestBed.inject(AuthJWTService);
        auth.isUserLogged = true;
        const clearSession = spyOn(auth, 'clearSession').and.callThrough();
        const navigate = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
        const error = jasmine.createSpy('error');
        client.get(url, { context: withSession() }).subscribe({ error });
        const request = http.expectOne(url);
        expect(request.request.headers.get('Authorization')).toBe(sentToken === null ? null : `Bearer ${sentToken}`);
        if (replaced) localStorage.setItem('auth', 'new-session');
        request.flush('', { status: 401, statusText: 'Unauthorized' });
        expect(error).toHaveBeenCalled();
        if (replaced) {
          expect(localStorage.getItem('auth')).toBe('new-session');
          expect(auth.isUserLogged).toBeTrue();
          expect(clearSession).not.toHaveBeenCalled();
          expect(navigate).not.toHaveBeenCalled();
        } else {
          expect(localStorage.getItem('auth')).toBeNull();
          expect(auth.isUserLogged).toBeFalse();
          expect(clearSession).toHaveBeenCalledTimes(1);
          expect(navigate).toHaveBeenCalledOnceWith(['/fantasy/login']);
        }
      });
    }
  }

  for (const currentUrl of [
    '/', '/admin/results', '/admin/prices?race=71#prices',
    '/fantasy/login', '/fantasy/login?returnUrl=%2Fadmin%2Fpenalties',
  ]) {
    for (const marked of [false, true]) {
      it(`handles a ${marked ? 'marked' : 'explicit bearer'} 401 at ${currentUrl} without losing the return URL`, () => {
        localStorage.setItem('auth', 'expired');
        const auth = TestBed.inject(AuthJWTService);
        auth.isUserLogged = true;
        const clearSession = spyOn(auth, 'clearSession').and.callThrough();
        const router = TestBed.inject(Router);
        spyOnProperty(router, 'url', 'get').and.returnValue(currentUrl);
        const navigate = spyOn(router, 'navigate').and.resolveTo(true);
        const error = jasmine.createSpy('error');
        client.get(url, marked ? { context: withSession() } : {
          headers: { Authorization: 'Bearer expired' },
        }).subscribe({ error });
        http.expectOne(url).flush('', { status: 401, statusText: 'Unauthorized' });

        expect(error).toHaveBeenCalledTimes(1);
        expect(clearSession).toHaveBeenCalledTimes(1);
        expect(localStorage.getItem('auth')).toBeNull();
        expect(auth.isUserLogged).toBeFalse();
        if (currentUrl.startsWith('/fantasy/login')) {
          expect(navigate).not.toHaveBeenCalled();
        } else if (currentUrl === '/') {
          expect(navigate).toHaveBeenCalledOnceWith(['/fantasy/login']);
        } else {
          expect(navigate).toHaveBeenCalledOnceWith(['/fantasy/login'], { queryParams: { returnUrl: currentUrl } });
        }
      });
    }
  }

  it('preserves the session on a marked foreign-origin 401', () => {
    localStorage.setItem('auth', 'session-token');
    const auth = TestBed.inject(AuthJWTService);
    auth.isUserLogged = true;
    const clearSession = spyOn(auth, 'clearSession').and.callThrough();
    const navigate = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
    client.get('https://foreign.example/x', { context: withSession() }).subscribe({ error: () => {} });
    const request = http.expectOne('https://foreign.example/x');
    expect(request.request.headers.has('Authorization')).toBeFalse();
    request.flush('', { status: 401, statusText: 'Unauthorized' });
    expect(localStorage.getItem('auth')).toBe('session-token');
    expect(auth.isUserLogged).toBeTrue();
    expect(clearSession).not.toHaveBeenCalled();
    expect(navigate).not.toHaveBeenCalled();
  });
});

describe('Authenticated errors and guards', () => {
  beforeEach(() => TestBed.configureTestingModule({ providers: [
    ...provideComponentTesting()
  ] }));
  afterEach(() => { TestBed.inject(HttpTestingController).verify(); localStorage.clear(); });

  it('clears the session and opens Fantasy login on an authenticated 401', () => {
    localStorage.setItem('auth', 'expired');
    const router = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
    TestBed.inject(HttpClient).get('/fantasy/fantasyElection', { headers: { Authorization: 'Bearer expired' } }).subscribe({ error: () => {} });
    TestBed.inject(HttpTestingController).expectOne('/fantasy/fantasyElection').flush('', { status: 401, statusText: 'Unauthorized' });
    expect(localStorage.getItem('auth')).toBeNull();
    expect(router).toHaveBeenCalledWith(['/fantasy/login']);
  });

  it('preserves the session and does not navigate on a 401 for a different bearer token', () => {
    localStorage.setItem('auth', 'session');
    const auth = TestBed.inject(AuthJWTService);
    auth.isUserLogged = true;
    const clearSession = spyOn(auth, 'clearSession').and.callThrough();
    const router = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);

    TestBed.inject(HttpClient).post('/account/changePassword', { password: 'new-password' }, {
      headers: { Authorization: 'Bearer invalid-recovery-token' }
    }).subscribe({ error: () => {} });
    TestBed.inject(HttpTestingController).expectOne('/account/changePassword')
      .flush('', { status: 401, statusText: 'Unauthorized' });

    expect(localStorage.getItem('auth')).toBe('session');
    expect(auth.isUserLogged).toBeTrue();
    expect(clearSession).not.toHaveBeenCalled();
    expect(router).not.toHaveBeenCalled();
  });

  for (const url of ['/account/changePassword', '/cache/update', '/penalties/save', '/sprints/save']) {
    it(`ends the expired session on a 401 from ${url}`, () => {
      localStorage.setItem('auth', 'expired');
      const router = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
      TestBed.inject(HttpClient).post(url, {}, { headers: { Authorization: 'Bearer expired' } })
        .subscribe({ error: () => {} });
      TestBed.inject(HttpTestingController).expectOne(url).flush('', { status: 401, statusText: 'Unauthorized' });
      expect(localStorage.getItem('auth')).toBeNull();
      expect(router).toHaveBeenCalledWith(['/fantasy/login']);
    });
  }

  for (const currentToken of [null, 'new-session']) {
    it(`handles a delayed 401 when the stored token becomes ${currentToken}`, () => {
      localStorage.setItem('auth', 'expired');
      const clearSession = spyOn(TestBed.inject(AuthJWTService), 'clearSession').and.callThrough();
      const router = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
      const error = jasmine.createSpy('error');
      TestBed.inject(HttpClient).get('/fantasy/fantasyElection', { headers: { Authorization: 'Bearer expired' } })
        .subscribe({ error });
      if (currentToken === null) localStorage.removeItem('auth');
      else localStorage.setItem('auth', currentToken);
      TestBed.inject(HttpTestingController).expectOne('/fantasy/fantasyElection')
        .flush('', { status: 401, statusText: 'Unauthorized' });
      expect(error).toHaveBeenCalled();
      expect(localStorage.getItem('auth')).toBe(currentToken);
      if (currentToken === null) {
        expect(clearSession).toHaveBeenCalled();
        expect(router).toHaveBeenCalledWith(['/fantasy/login']);
      } else {
        expect(clearSession).not.toHaveBeenCalled();
        expect(router).not.toHaveBeenCalled();
      }
    });
  }

  it('preserves the session on an authenticated 403', () => {
    localStorage.setItem('auth', 'session');
    const router = spyOn(TestBed.inject(Router), 'navigate');
    TestBed.inject(HttpClient).post('/cache/update', {}, { headers: { Authorization: 'Bearer session' } })
      .subscribe({ error: () => {} });
    TestBed.inject(HttpTestingController).expectOne('/cache/update').flush('', { status: 403, statusText: 'Forbidden' });
    expect(localStorage.getItem('auth')).toBe('session');
    expect(router).not.toHaveBeenCalled();
  });

  for (const [url, headers] of [
    ['/drivers/all', {}],
    ['/account/login', { Authorization: 'Bearer session' }],
    ['/account/register', { Authorization: 'Bearer session' }]
  ] as const) {
    it(`preserves the session on a 401 from ${url}`, () => {
      localStorage.setItem('auth', 'session');
      const router = spyOn(TestBed.inject(Router), 'navigate');
      TestBed.inject(HttpClient).get(url, { headers }).subscribe({ error: () => {} });
      TestBed.inject(HttpTestingController).expectOne(url).flush('', { status: 401, statusText: 'Unauthorized' });
      expect(localStorage.getItem('auth')).toBe('session');
      expect(router).not.toHaveBeenCalled();
    });
  }

  it('uses session validation in both guards and redirects admins to the real login route', () => {
    localStorage.setItem('auth', 'broken');
    const router = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
    expect(TestBed.runInInjectionContext(() => adminGuard({} as any, { url: '/admin/results' } as any))).toBeFalse();
    expect(router).toHaveBeenCalledWith(['/fantasy/login'], { queryParams: { returnUrl: '/admin/results' } });
    expect(TestBed.runInInjectionContext(() => loginGuard({} as any, {} as any))).toBeTrue();
    expect(TestBed.inject(AuthJWTService).isUserLogged).toBeFalse();
  });
});
