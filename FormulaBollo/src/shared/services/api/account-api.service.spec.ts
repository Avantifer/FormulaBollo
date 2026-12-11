import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { AccountApiService } from './account-api.service';
import { environment } from '../../../environments/environment';

describe('AccountApiService', () => {
  beforeEach(() => localStorage.removeItem('device'));
  afterEach(() => localStorage.removeItem('device'));

  for (const operation of ['login', 'changePassword', 'deleteAccount'] as const) {
    for (const device of [null, 'remembered-device']) {
      it(`${operation} envía el dispositivo si existe y conserva el cuerpo de respuesta`, () => {
        TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
        const http = TestBed.inject(HttpTestingController);
        const service = TestBed.inject(AccountApiService);
        if (device) localStorage.setItem('device', device);
        const response = jasmine.createSpy('response');
        if (operation === 'login') service.login({ username: 'ana', password: 'clave actual' }).subscribe(response);
        if (operation === 'changePassword') service.changePassword('nueva clave', 'session').subscribe(response);
        if (operation === 'deleteAccount') service.deleteAccount('clave actual', 'session').subscribe(response);
        const request = http.expectOne(`${environment.apiUrl}/account/${operation === 'deleteAccount' ? 'me' : operation}`);
        expect(request.request.headers.get('X-Device-Token')).toBe(device);
        expect(request.request.headers.get('Authorization')).toBe(operation === 'login' ? null : 'Bearer session');
        expect(request.request.body).toEqual(operation === 'login' ? { username: 'ana', password: 'clave actual' }
          : operation === 'changePassword' ? { password: 'nueva clave' } : { currentPassword: 'clave actual' });
        request.flush('respuesta', { headers: { 'X-Device-Token': 'new-device' } });
        expect(response).toHaveBeenCalledOnceWith('respuesta');
        expect(localStorage.getItem('device')).toBe(operation === 'deleteAccount' ? null : 'new-device');
        http.verify();
      });
    }

    it(`${operation} conserva el dispositivo cuando falla la petición`, () => {
      TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
      const http = TestBed.inject(HttpTestingController);
      const service = TestBed.inject(AccountApiService);
      localStorage.setItem('device', 'remembered-device');
      const error = jasmine.createSpy('error');
      if (operation === 'login') service.login({ username: 'ana', password: 'incorrecta' }).subscribe({ error });
      if (operation === 'changePassword') service.changePassword('nueva clave', 'session').subscribe({ error });
      if (operation === 'deleteAccount') service.deleteAccount('incorrecta', 'session').subscribe({ error });
      http.expectOne(`${environment.apiUrl}/account/${operation === 'deleteAccount' ? 'me' : operation}`)
        .flush('error', { status: 429, statusText: 'Too Many Requests', headers: { 'X-Device-Token': 'ignored' } });
      expect(error).toHaveBeenCalled();
      expect(localStorage.getItem('device')).toBe('remembered-device');
      http.verify();
    });
  }

  for (const operation of ['login', 'changePassword'] as const) {
    it(`${operation} conserva el dispositivo si no recibe la cabecera`, () => {
      TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
      const http = TestBed.inject(HttpTestingController);
      const service = TestBed.inject(AccountApiService);
      localStorage.setItem('device', 'remembered-device');
      if (operation === 'login') service.login({ username: 'ana', password: 'clave' }).subscribe();
      else service.changePassword('nueva clave', 'recovery').subscribe();
      http.expectOne(`${environment.apiUrl}/account/${operation}`).flush('ok');
      expect(localStorage.getItem('device')).toBe('remembered-device');
      http.verify();
    });
  }
  for (const operation of ['confirmEmail', 'exchangeRecoveryToken', 'resendConfirmation', 'me', 'deleteAccount', 'logout'] as const) {
    it(`respeta el contrato de ${operation}`, () => {
      TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
      const http = TestBed.inject(HttpTestingController);
      const service = TestBed.inject(AccountApiService);
      const response = jasmine.createSpy('response');
      if (operation === 'confirmEmail') service.confirmEmail('email-token').subscribe(response);
      if (operation === 'exchangeRecoveryToken') service.exchangeRecoveryToken('email-token').subscribe(response);
      if (operation === 'resendConfirmation') service.resendConfirmation('session-token').subscribe(response);
      if (operation === 'me') service.me('session-token').subscribe(response);
      if (operation === 'logout') service.logout('session-token').subscribe(response);
      if (operation === 'deleteAccount') service.deleteAccount('clave actual', 'session-token').subscribe(response);
      const request = http.expectOne(`${environment.apiUrl}/account/${operation === 'deleteAccount' ? 'me' : operation === 'exchangeRecoveryToken' ? 'exchangeRecovery' : operation}`);
      expect(request.request.method).toBe(operation === 'me' ? 'GET' : operation === 'deleteAccount' ? 'DELETE' : 'POST');
      const publicTokenRequest = operation === 'confirmEmail' || operation === 'exchangeRecoveryToken';
      expect(request.request.headers.get('Authorization')).toBe(publicTokenRequest ? null : 'Bearer session-token');
      expect(request.request.body).toEqual(publicTokenRequest ? { token: 'email-token' } : operation === 'deleteAccount' ? { currentPassword: 'clave actual' } : null);
      expect(request.request.params.keys()).toEqual([]);
      expect(request.request.responseType).toBe(operation === 'me' ? 'json' : 'text');
      const body = operation === 'me' ? { username: 'ana', emailConfirmed: false } : 'ok';
      request.flush(body);
      expect(response).toHaveBeenCalledOnceWith(body);
      http.verify();
    });
  }

  it('envía el correo de recuperación en el cuerpo JSON sin parámetros en la URL', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const http = TestBed.inject(HttpTestingController);
    const email = 'ana+fantasy@example.com';

    TestBed.inject(AccountApiService).recoverPassword(email).subscribe();

    const request = http.expectOne(req => req.url === `${environment.apiUrl}/account/recoverPassword`);
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual({ email });
    expect(request.request.params.keys()).toEqual([]);
    expect(request.request.urlWithParams).toBe(`${environment.apiUrl}/account/recoverPassword`);
    expect(request.request.headers.get('Content-Type')).toBe('application/json');
    request.flush('ok');
    http.verify();
  });

  it('envía la contraseña por JSON y el token por Authorization, sin parámetros en la URL', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const http = TestBed.inject(HttpTestingController);

    TestBed.inject(AccountApiService).changePassword('secreto & nuevo', 'recovery-token').subscribe();

    const request = http.expectOne(`${environment.apiUrl}/account/changePassword`);
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual({ password: 'secreto & nuevo' });
    expect(request.request.params.keys()).toEqual([]);
    expect(request.request.headers.get('Authorization')).toBe('Bearer recovery-token');
    request.flush('ok');
    http.verify();
  });
});
