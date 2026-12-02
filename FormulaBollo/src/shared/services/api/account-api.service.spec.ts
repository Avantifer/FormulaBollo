import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { AccountApiService } from './account-api.service';
import { environment } from '../../../environments/environment';

describe('AccountApiService', () => {
  for (const operation of ['confirmEmail', 'resendConfirmation', 'me', 'deleteAccount', 'logout'] as const) {
    it(`respeta el contrato de ${operation}`, () => {
      TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
      const http = TestBed.inject(HttpTestingController);
      const service = TestBed.inject(AccountApiService);
      const response = jasmine.createSpy('response');
      if (operation === 'confirmEmail') service.confirmEmail('email-token').subscribe(response);
      if (operation === 'resendConfirmation') service.resendConfirmation('session-token').subscribe(response);
      if (operation === 'me') service.me('session-token').subscribe(response);
      if (operation === 'logout') service.logout('session-token').subscribe(response);
      if (operation === 'deleteAccount') service.deleteAccount('clave actual', 'session-token').subscribe(response);
      const request = http.expectOne(`${environment.apiUrl}/account/${operation === 'deleteAccount' ? 'me' : operation}`);
      expect(request.request.method).toBe(operation === 'me' ? 'GET' : operation === 'deleteAccount' ? 'DELETE' : 'POST');
      expect(request.request.headers.get('Authorization')).toBe(operation === 'confirmEmail' ? null : 'Bearer session-token');
      expect(request.request.body).toEqual(operation === 'confirmEmail' ? { token: 'email-token' } : operation === 'deleteAccount' ? { currentPassword: 'clave actual' } : null);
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
