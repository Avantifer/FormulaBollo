import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpTestingController } from '@angular/common/http/testing';
import { provideComponentTesting } from '../../../../testing/component-test-providers';
import { FantasyRecoverPasswordComponent } from './fantasy-recover-password.component';
import { ActivatedRoute, Router } from '@angular/router';
import { of } from 'rxjs';
import { SeasonApiService } from '../../../../shared/services/api/season-api.service';
import { environment } from '../../../../environments/environment';
import { Location } from '@angular/common';
import { routes } from '../../../app.routes';
import { recoverPasswordGuard } from '../../../../shared/guards/RecoverPasswordGuard';

describe('FantasyRecoverPasswordComponent', () => {
  let fixture: ComponentFixture<FantasyRecoverPasswordComponent>;
  let component: FantasyRecoverPasswordComponent;
  let http: HttpTestingController;
  const encode = (value: object) => btoa(JSON.stringify(value)).replace(/=/g, '').replace(/\+/g, '-').replace(/\//g, '_');
  const token = `${encode({ alg: 'HS256' })}.${encode({ userId: '42', exp: 4102444800 })}.signature`;
  const exchangedToken = 'exchanged-token';
  let routeToken: string;
  const create = () => {
    fixture = TestBed.createComponent(FantasyRecoverPasswordComponent); component = fixture.componentInstance;
    fixture.detectChanges();
  };
  const acceptExchange = () => {
    http.expectOne(`${environment.apiUrl}/account/exchangeRecovery`).flush(exchangedToken);
    fixture.detectChanges();
  };
  const input = (id: string, value: string) => {
    const field = fixture.nativeElement.querySelector('#' + id); field.value = value;
    field.dispatchEvent(new Event('input')); fixture.detectChanges();
  };
  const complete = () => { input('password1', 'nueva-clave'); input('password2', 'nueva-clave'); };
  beforeEach(async () => {
    routeToken = token;
    await TestBed.configureTestingModule({
      imports: [FantasyRecoverPasswordComponent], providers: [
        ...provideComponentTesting(),
        { provide: SeasonApiService, useValue: { getSeasonOfFantasy: () => of([]) } },
        { provide: ActivatedRoute, useValue: { snapshot: { paramMap: { get: () => routeToken } } } }
      ]
    }).compileComponents();
    spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
    spyOn(TestBed.inject(Location), 'replaceState');
    http = TestBed.inject(HttpTestingController);
  });
  afterEach(() => { fixture?.destroy(); http.verify(); });

  it('exchanges once at creation, removes the URL and blocks submission until it finishes', () => {
    const storageWrite = spyOn(Storage.prototype, 'setItem');
    create(); complete(); component.recoverPassword();
    expect(fixture.nativeElement.querySelector('[type="submit"]').disabled).toBeTrue();
    http.expectNone(req => req.url.endsWith('/account/changePassword'));
    const request = http.expectOne(`${environment.apiUrl}/account/exchangeRecovery`);
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual({ token });
    expect(request.request.headers.has('Authorization')).toBeFalse();
    expect(TestBed.inject(Location).replaceState).toHaveBeenCalledOnceWith('/fantasy/recoverPassword');
    request.flush(exchangedToken); fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[type="submit"]').disabled).toBeFalse();
    fixture.detectChanges();
    http.expectNone(req => req.url.endsWith('/account/exchangeRecovery'));
    expect(storageWrite).not.toHaveBeenCalled();
  });

  for (const status of [400, 500]) {
    it('shows expired and prevents submission if exchange fails with ' + status, async () => {
      create();
      http.expectOne(`${environment.apiUrl}/account/exchangeRecovery`)
        .flush('invalid', { status, statusText: 'Error' });
      fixture.detectChanges(); await fixture.whenStable();
      expect(fixture.nativeElement.textContent).toContain('Enlace caducado');
      expect(fixture.nativeElement.querySelector('form')).toBeNull();
      component.recoverPassword();
      http.expectNone(req => req.url.endsWith('/account/changePassword'));
      expect(document.activeElement).toBe(fixture.nativeElement.querySelector('h2[tabindex="-1"]'));
    });
  }

  it('shows expired without calling the API when the clean route has no token', () => {
    routeToken = ''; create();
    expect(fixture.nativeElement.textContent).toContain('Enlace caducado');
    expect(fixture.nativeElement.querySelector('form')).toBeNull();
    http.expectNone(req => req.url.includes('/account/'));
  });

  it('loads the same guarded component for both recovery routes', async () => {
    for (const path of ['fantasy/recoverPassword/:token', 'fantasy/recoverPassword']) {
      const route = routes.find(route => route.path === path);
      expect(route?.canActivate).toEqual([recoverPasswordGuard]);
      expect(await route?.loadComponent?.()).toBe(FantasyRecoverPasswordComponent);
    }
  });

  it('marks requirements, validates mismatches and refuses invalid submissions', () => {
    create(); acceptExchange();
    input('password1', '1234567');
    expect(fixture.nativeElement.querySelector('#password1-error').textContent).toContain('La contraseña debe tener al menos 8 caracteres');
    expect(fixture.nativeElement.querySelector('[type="submit"]').disabled).toBeTrue();
    input('password1', 'é'.repeat(36)); input('password2', 'different');
    expect(fixture.nativeElement.querySelector('#password2-error').textContent).toContain('Las dos contraseñas no coinciden');
    input('password2', 'é'.repeat(36));
    expect(fixture.nativeElement.querySelectorAll('[data-satisfied="true"]').length).toBe(2);
    input('password1', '');
    expect(fixture.nativeElement.querySelector('#password1-error').textContent).toContain('Necesitas poner una contraseña');
    component.recoverPassword(); http.expectNone(req => req.url.endsWith('/account/changePassword'));
  });

  it('uses only the exchanged token and sends only the new password in the body without storing tokens', () => {
    const storageWrite = spyOn(Storage.prototype, 'setItem');
    create(); acceptExchange();
    complete(); component.recoverPassword();
    const request = http.expectOne(`${environment.apiUrl}/account/changePassword`);
    expect(request.request.body).toEqual({ password: 'nueva-clave' });
    expect(request.request.headers.get('Authorization')).toBe(`Bearer ${exchangedToken}`);
    expect(request.request.params.keys()).toEqual([]); request.flush('ok');
    expect(TestBed.inject(Router).navigate).toHaveBeenCalledWith(['/fantasy/login']);
    expect(storageWrite).not.toHaveBeenCalled();
  });

  it('preserves entered passwords after a server error and allows retrying', () => {
    create(); acceptExchange();
    complete(); component.recoverPassword();
    http.expectOne(req => req.url.endsWith('/account/changePassword')).flush('failed', { status: 500, statusText: 'Error' }); fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[role="alert"]').textContent).toContain('No se pudo cambiar la contraseña.');
    expect(component.recoverPasswordForm.controls.password1.value).toBe('nueva-clave');
    expect(fixture.nativeElement.querySelector('[type="submit"]').disabled).toBeFalse();
  });

  for (const status of [401, 403]) {
    it('shows the expired-link state for HTTP ' + status, async () => {
      create(); acceptExchange();
      complete(); component.recoverPassword();
      http.expectOne(req => req.url.endsWith('/account/changePassword')).flush('expired', { status, statusText: 'Expired' }); fixture.detectChanges(); await fixture.whenStable();
      expect(fixture.nativeElement.textContent).toContain('Enlace caducado');
      expect(fixture.nativeElement.querySelector('form')).toBeNull();
      expect(document.activeElement).toBe(fixture.nativeElement.querySelector('h2[tabindex="-1"]'));
      expect(fixture.nativeElement.querySelector('a[routerLink="/fantasy/login"]').getAttribute('href')).toContain('recover=true');
    });
  }
});
