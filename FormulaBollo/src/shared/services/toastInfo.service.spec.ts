import { HttpErrorResponse } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import { MessageService } from 'primeng/api';
import { MessageInfoService } from './toastInfo.service';

describe('MessageInfoService', () => {
  let messages: jasmine.SpyObj<MessageService>;
  let service: MessageInfoService;

  beforeEach(() => {
    messages = jasmine.createSpyObj<MessageService>('MessageService', ['add']);
    TestBed.configureTestingModule({ providers: [{ provide: MessageService, useValue: messages }] });
    service = TestBed.inject(MessageInfoService);
    spyOn(console, 'log');
  });

  for (const error of [
    new HttpErrorResponse({ status: 401, statusText: 'Unauthorized', url: '/admin/results' }),
    { status: 401, error: 'Unauthorized', message: 'Http failure response: 401' }
  ]) {
    it(`shows exactly one Spanish session expiry toast for ${error.constructor.name}`, () => {
      service.showError(error, error);
      expect(messages.add).toHaveBeenCalledOnceWith({
        severity: 'error', detail: 'Tu sesión ha caducado. Vuelve a iniciar sesión.'
      });
      expect(messages.add.calls.mostRecent().args[0].detail).not.toContain('Http failure');
    });
  }

  it('preserves explicit strings even when the error is a 401', () => {
    service.showError('Credenciales incorrectas', new HttpErrorResponse({ status: 401 }));
    expect(messages.add).toHaveBeenCalledOnceWith({ severity: 'error', detail: 'Credenciales incorrectas' });
  });

  it('preserves other HTTP error messages', () => {
    const error = new HttpErrorResponse({ status: 500, error: { message: 'Error del servidor' } });
    service.showError(error, error);
    expect(messages.add).toHaveBeenCalledOnceWith({ severity: 'error', detail: 'Error del servidor' });
  });
});
