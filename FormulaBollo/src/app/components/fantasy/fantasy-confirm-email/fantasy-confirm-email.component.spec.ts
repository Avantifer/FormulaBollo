import { Location } from '@angular/common';
import { HttpTestingController } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ActivatedRoute } from '@angular/router';
import { of } from 'rxjs';
import { provideComponentTesting } from '../../../../testing/component-test-providers';
import { SeasonApiService } from '../../../../shared/services/api/season-api.service';
import { environment } from '../../../../environments/environment';
import { routes } from '../../../app.routes';
import { FantasyConfirmEmailComponent } from './fantasy-confirm-email.component';

describe('FantasyConfirmEmailComponent', () => {
  let fixture: ComponentFixture<FantasyConfirmEmailComponent>;
  let http: HttpTestingController;
  let token: string;

  beforeEach(() => {
    token = 'email-token';
    TestBed.configureTestingModule({
      imports: [FantasyConfirmEmailComponent],
      providers: [
        ...provideComponentTesting(),
        { provide: SeasonApiService, useValue: { getSeasonOfFantasy: () => of([]) } },
        { provide: ActivatedRoute, useValue: { snapshot: { paramMap: { get: () => token } } } }
      ]
    });
    http = TestBed.inject(HttpTestingController);
    spyOn(TestBed.inject(Location), 'replaceState');
  });
  afterEach(() => { fixture?.destroy(); http.verify(); });
  const create = () => { fixture = TestBed.createComponent(FantasyConfirmEmailComponent); fixture.detectChanges(); };

  it('confirma una sola vez sin sesión y retira el enlace del historial', async () => {
    create();
    expect(fixture.nativeElement.querySelector('[role="status"]').textContent).toContain('Confirmando tu correo');
    const request = http.expectOne(`${environment.apiUrl}/account/confirmEmail`);
    expect(request.request.body).toEqual({ token: 'email-token' });
    expect(request.request.headers.has('Authorization')).toBeFalse();
    expect(TestBed.inject(Location).replaceState).toHaveBeenCalledOnceWith('/fantasy/confirmEmail');
    fixture.detectChanges();
    request.flush('Correo confirmado');
    fixture.detectChanges(); await fixture.whenStable();
    expect(fixture.nativeElement.querySelector('[role="status"]').textContent).toContain('Correo confirmado');
    expect(fixture.nativeElement.querySelector('a').getAttribute('href')).toBe('/fantasy/team');
    expect(document.activeElement).toBe(fixture.nativeElement.querySelector('h2[tabindex="-1"]'));
  });

  it('permite pedir otro enlace desde Tu equipo cuando el enlace no es válido', async () => {
    create();
    http.expectOne(req => req.url.endsWith('/account/confirmEmail')).flush('El enlace no es válido o ha caducado', { status: 400, statusText: 'Bad Request' });
    fixture.detectChanges(); await fixture.whenStable();
    expect(fixture.nativeElement.querySelector('[role="alert"]').textContent).toContain('El enlace no es válido o ha caducado');
    expect(fixture.nativeElement.querySelector('a').getAttribute('href')).toBe('/fantasy/team');
    expect(document.activeElement).toBe(fixture.nativeElement.querySelector('h2[tabindex="-1"]'));
  });

  it('distingue un fallo de conexión de un enlace caducado', () => {
    create();
    http.expectOne(req => req.url.endsWith('/account/confirmEmail')).flush('', { status: 503, statusText: 'Unavailable' });
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[role="alert"]').textContent).toContain('No se ha podido confirmar tu correo');
  });

  it('no envía tokens vacíos al abrir la dirección limpia', () => {
    token = ''; create();
    http.expectNone(req => req.url.endsWith('/account/confirmEmail'));
    expect(fixture.nativeElement.querySelector('[role="alert"]').textContent).toContain('El enlace no es válido o ha caducado');
  });

  it('expone la ruta pública con un título fijo y admite recargar la dirección limpia', async () => {
    for (const path of ['fantasy/confirmEmail/:token', 'fantasy/confirmEmail']) {
      const route = routes.find(route => route.path === path);
      expect(route).toBeDefined();
      expect(route?.canActivate ?? []).toEqual([]);
      expect(route?.title).toBe('Confirmar correo');
      expect(await route?.loadComponent?.()).toBe(FantasyConfirmEmailComponent);
    }
  });
});
