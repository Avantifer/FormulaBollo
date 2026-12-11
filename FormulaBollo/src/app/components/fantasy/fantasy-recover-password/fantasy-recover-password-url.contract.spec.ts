import { Location } from '@angular/common';
import { provideLocationMocks } from '@angular/common/testing';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Component, provideZonelessChangeDetection } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { MessageService } from 'primeng/api';
import { of } from 'rxjs';
import { environment } from '../../../../environments/environment';
import { SeasonApiService } from '../../../../shared/services/api/season-api.service';
import { authInterceptor } from '../../../../shared/services/auth.interceptor';
import { routes } from '../../../app.routes';

@Component({ template: '<p>Otra pagina</p>' })
class OtherPageProbe {}

describe('Password recovery URL safety contract', () => {
  const cleanUrl = '/fantasy/recoverPassword';
  const encode = (value: object) => btoa(JSON.stringify(value)).replace(/=/g, '').replace(/\+/g, '-').replace(/\//g, '_');
  const token = `${encode({ alg: 'HS256', typ: 'JWT' })}.${encode({ userId: '42', exp: 4102444800 })}.signature`;
  let http: HttpTestingController;
  let location: Location;
  let replace: jasmine.Spy;

  beforeEach(() => {
    localStorage.clear();
    TestBed.configureTestingModule({ providers: [
      provideZonelessChangeDetection(),
      provideHttpClient(withInterceptors([authInterceptor])),
      provideHttpClientTesting(),
      provideRouter([
        ...routes.filter(route => route.path?.startsWith('fantasy/recoverPassword')),
        { path: '**', component: OtherPageProbe }
      ]),
      provideLocationMocks(),
      MessageService,
      { provide: SeasonApiService, useValue: { getSeasonOfFantasy: () => of([]) } }
    ] });
    http = TestBed.inject(HttpTestingController);
    location = TestBed.inject(Location);
    replace = spyOn(location, 'replaceState').and.callThrough();
  });

  afterEach(() => { http.verify(); localStorage.clear(); });

  it('replaces the token history entry immediately and submits the in-memory token in Authorization', async () => {
    const harness = await RouterTestingHarness.create();
    await harness.navigateByUrl(`${cleanUrl}/${token}`);
    expect(location.path()).toBe(cleanUrl);
    expect(replace.calls.allArgs().some(args => args[0] === cleanUrl)).toBeTrue();
    const exchange = http.expectOne({ method: 'POST', url: `${environment.apiUrl}/account/exchangeRecovery` });
    expect(exchange.request.body).toEqual({ token });
    expect(exchange.request.headers.has('Authorization')).toBeFalse();
    exchange.flush('exchanged-token');
    harness.detectChanges();
    const root = harness.routeNativeElement!;
    for (const id of ['password1', 'password2']) {
      const input = root.querySelector<HTMLInputElement>(`#${id}`)!;
      input.value = 'nueva-clave';
      input.dispatchEvent(new Event('input'));
    }
    harness.detectChanges();
    root.querySelector<HTMLFormElement>('form')!.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));
    const request = http.expectOne({ method: 'POST', url: `${environment.apiUrl}/account/changePassword` });
    expect(request.request.headers.get('Authorization')).toBe('Bearer exchanged-token');
    expect(request.request.body).toEqual({ password: 'nueva-clave' });
    expect(request.request.urlWithParams).not.toContain(token);
    request.flush('Failed', { status: 500, statusText: 'Server error' });
    harness.detectChanges();
    expect(location.path()).toBe(cleanUrl);
    expect(localStorage.getItem('auth')).toBeNull();
    expect(Object.values(localStorage)).not.toContain(token);
    expect(Object.values(sessionStorage)).not.toContain(token);
  });

  it('opens the registered clean route after reload with enlace caducado and no password form', async () => {
    // A fresh harness has no component or token in memory, as on reload.
    const harness = await RouterTestingHarness.create(cleanUrl);
    expect(location.path()).toBe(cleanUrl);
    expect(harness.routeNativeElement?.textContent?.toLowerCase()).toContain('enlace caducado');
    expect(harness.routeNativeElement?.querySelector('form')).toBeNull();
    http.expectNone(request => request.url.endsWith('/account/changePassword'));
  });

  it('lets an expired recovery link reach the expired message instead of redirecting in the guard', async () => {
    const expiredToken = `${encode({ alg: 'HS256' })}.${encode({ userId: '42', exp: 1 })}.signature`;
    const harness = await RouterTestingHarness.create(`${cleanUrl}/${expiredToken}`);
    http.expectOne(`${environment.apiUrl}/account/exchangeRecovery`)
      .flush('invalid', { status: 400, statusText: 'Bad Request' });
    harness.detectChanges();
    expect(location.path()).toBe(cleanUrl);
    expect(harness.routeNativeElement?.textContent?.toLowerCase()).toContain('enlace caducado');
    expect(harness.routeNativeElement?.querySelector('form')).toBeNull();
    http.expectNone(request => request.url.endsWith('/account/changePassword'));
  });
});
