import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpTestingController } from '@angular/common/http/testing';
import { Router } from '@angular/router';
import { of } from 'rxjs';
import { provideComponentTesting } from '../../../../testing/component-test-providers';
import { SeasonApiService } from '../../../../shared/services/api/season-api.service';
import { FantasyRegisterComponent } from './fantasy-register.component';
import { MessageInfoService } from '../../../../shared/services/toastInfo.service';
import { LEGAL_NOTICE_TEXT } from '../privacy-notice';

describe('FantasyRegisterComponent', () => {
  let fixture: ComponentFixture<FantasyRegisterComponent>;
  let http: HttpTestingController;
  const input = (id: string, value: string) => {
    const field = fixture.nativeElement.querySelector('#fantasy-register-' + id);
    field.value = value; field.dispatchEvent(new Event('input')); fixture.detectChanges();
  };
  const complete = () => {
    input('username', 'user'); input('mail', 'user@example.com'); input('password', 'nueva-clave'); input('passwordRepeated', 'nueva-clave');
  };
  beforeEach(async () => {
    await TestBed.configureTestingModule({ imports: [FantasyRegisterComponent], providers: [...provideComponentTesting(), { provide: SeasonApiService, useValue: { getSeasonOfFantasy: () => of([]) } }] }).compileComponents();
    spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
    fixture = TestBed.createComponent(FantasyRegisterComponent); http = TestBed.inject(HttpTestingController); fixture.detectChanges();
  });
  afterEach(() => { fixture.destroy(); http.verify(); localStorage.clear(); });

  it('informa del uso de los datos antes de enviar, también con el formulario incompleto', () => {
    const notice = fixture.nativeElement.querySelector('#privacy-notice');
    expect(notice?.textContent).toContain('Guardamos tu usuario, tu correo y tus elecciones de Fantasy para que puedas jugar. Puedes eliminar tu cuenta cuando quieras desde Tu equipo.');
    expect(notice?.compareDocumentPosition(fixture.nativeElement.querySelector('[type="submit"]')) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(LEGAL_NOTICE_TEXT.trim().length).toBeGreaterThan(0);
    expect(notice?.querySelector('#legal-notice')?.textContent.trim()).toBe(LEGAL_NOTICE_TEXT);
    expect(fixture.nativeElement.querySelector('[type="checkbox"]')).toBeNull();
    complete();
    expect(fixture.nativeElement.querySelector('#privacy-notice')).not.toBeNull();
  });

  it('muestra el texto legal adicional solo cuando está disponible', () => {
    fixture.destroy();
    fixture = TestBed.createComponent(FantasyRegisterComponent);
    Object.defineProperty(fixture.componentInstance, 'legalNoticeText', { value: 'Texto facilitado por el titular' });
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('#legal-notice')?.textContent).toBe('Texto facilitado por el titular');
  });

  it('marks requirements while typing, preserves exact errors and rejects mismatches', () => {
    expect(fixture.nativeElement.querySelector('[type="submit"]').disabled).toBeTrue();
    input('password', '1234567');
    expect(fixture.nativeElement.querySelector('#fantasy-register-password-error').textContent).toContain('La contraseña debe tener al menos 8 caracteres');
    input('password', '😀'.repeat(8)); input('passwordRepeated', 'different');
    expect(fixture.nativeElement.querySelector('#fantasy-register-passwordRepeated-error').textContent).toContain('Las dos contraseñas no coinciden');
    expect(fixture.nativeElement.querySelectorAll('[data-satisfied="true"]').length).toBe(1);
    input('passwordRepeated', '😀'.repeat(8));
    expect(fixture.nativeElement.querySelectorAll('[data-satisfied="true"]').length).toBe(2);
    input('password', '');
    expect(fixture.nativeElement.querySelector('#fantasy-register-password-error').textContent).toContain('Necesitas poner una contraseña');
    fixture.componentInstance.register(); http.expectNone(req => req.url.endsWith('/account/register'));
  });

  it('validates email and shows server errors as an alert without losing fields', () => {
    input('mail', 'incorrect');
    expect(fixture.nativeElement.querySelector('#fantasy-register-mail-error').textContent).toContain('Necesitas poner un correo correcto.');
    complete(); fixture.componentInstance.register();
    http.expectOne(req => req.url.endsWith('/account/register')).flush('Usuario o correo ya existente', { status: 409, statusText: 'Conflict' }); fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[role="alert"]').textContent).toContain('Usuario o correo ya existente');
    expect(fixture.componentInstance.registerForm.controls.username.value).toBe('user');
    input('username', 'new-user'); expect(fixture.nativeElement.querySelector('[role="alert"]')).toBeNull();
  });

  it('keeps automatic authentication and navigation after successful registration', () => {
    const toast = spyOn(TestBed.inject(MessageInfoService), 'showSuccess');
    complete(); fixture.nativeElement.querySelector('[type="submit"]').click();
    const request = http.expectOne(req => req.url.endsWith('/account/register'));
    expect(request.request.body.email).toBe('user@example.com'); request.flush('test-token'); fixture.detectChanges();
    expect(localStorage.getItem('auth')).toBe('test-token');
    expect(TestBed.inject(Router).navigate).toHaveBeenCalledWith(['/fantasy']);
    expect(fixture.nativeElement.querySelector('[role="status"]').textContent).toContain('Te has registrado correctamente');
    expect(fixture.nativeElement.querySelector('a.auth-primary').getAttribute('href')).toBe('/fantasy/team');
    const success = fixture.nativeElement.querySelector('[role="status"]') as HTMLElement;
    expect(success.classList).toContain('border-l-sector-up');
    expect(success.classList).toContain('[&>i]:text-sector-up');
    expect(success.className).not.toContain('sector-down');
    expect(success.className).not.toContain('!');
    const root = document.documentElement;
    const wasDark = root.classList.contains('dark');
    const token = document.createElement('span');
    token.style.color = 'var(--sector-up)';
    success.append(token);
    try {
      for (const dark of [false, true]) {
        root.classList.toggle('dark', dark);
        const color = getComputedStyle(token).color;
        expect(getComputedStyle(success).borderLeftColor).toBe(color);
        expect(getComputedStyle(success).borderLeftWidth).toBe('6px');
        expect(getComputedStyle(success.querySelector('i')!).color).toBe(color);
      }
    } finally { token.remove(); root.classList.toggle('dark', wasDark); }
    expect(fixture.nativeElement.querySelector('[role="status"]').textContent).toContain('Confirma tu correo con el enlace que te hemos enviado para poder guardar tu equipo.');
    expect(fixture.nativeElement.textContent).not.toContain('elige tus 3 pilotos');
    expect(toast).toHaveBeenCalledOnceWith('Te has registrado correctamente. Confirma tu correo con el enlace que te hemos enviado para poder guardar tu equipo.');
  });
});
