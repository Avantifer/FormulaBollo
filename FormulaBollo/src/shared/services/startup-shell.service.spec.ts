import { Component, provideZonelessChangeDetection, ChangeDetectionStrategy } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { NavigationCancel, NavigationEnd, NavigationError, NavigationStart, provideRouter, Router, RouterOutlet } from '@angular/router';
import { Subject } from 'rxjs';
import { StartupShellService } from './startup-shell.service';

@Component({ changeDetection: ChangeDetectionStrategy.Eager,
 template: '<h1>Lazy route is rendered</h1>' })
class LazyPage {}

@Component({ imports: [RouterOutlet], changeDetection: ChangeDetectionStrategy.Eager,
 template: '<router-outlet />' })
class ShellHost {}

describe('Static startup shell handoff', () => {
  let shell: HTMLElement;
  let root: HTMLElement;

  beforeEach(() => {
    shell = document.createElement('div');
    shell.id = 'startup-shell';
    shell.textContent = 'Static content';
    root = document.createElement('app-root');
    root.setAttribute('aria-hidden', 'true');
    root.inert = true;
    document.body.append(shell, root);
  });

  afterEach(() => { shell.remove(); root.remove(); });

  it('keeps content throughout a pending lazy load and swaps after the route renders', async () => {
    let resolvePage!: (page: typeof LazyPage) => void;
    const pending = new Promise<typeof LazyPage>(resolve => { resolvePage = resolve; });
    TestBed.configureTestingModule({ providers: [
      provideZonelessChangeDetection(),
      provideRouter([{ path: 'lazy', loadComponent: () => pending }])
    ] });
    const fixture = TestBed.createComponent(ShellHost);
    root.append(fixture.nativeElement);
    TestBed.inject(StartupShellService).watch();
    fixture.detectChanges();
    const navigating = TestBed.inject(Router).navigateByUrl('/lazy');
    await new Promise(resolve => setTimeout(resolve, 0));
    expect(shell.isConnected).toBeTrue();
    expect(root.inert).toBeTrue();
    resolvePage(LazyPage);
    await navigating;
    fixture.detectChanges();
    await fixture.whenStable();
    expect(root.textContent).toContain('Lazy route is rendered');
    expect(shell.isConnected).toBeFalse();
    expect(root.hasAttribute('aria-hidden')).toBeFalse();
    expect(root.inert).toBeFalse();
    fixture.destroy();
  });

  for (const event of [new NavigationEnd(1, '/', '/home'), new NavigationCancel(1, '/', 'guard'), new NavigationError(1, '/', Error('chunk failed'))]) {
    it(`removes once after rendering on ${event.constructor.name}`, () => {
      const events = new Subject();
      TestBed.configureTestingModule({ providers: [
        provideZonelessChangeDetection(), { provide: Router, useValue: { events } }
      ] });
      TestBed.inject(StartupShellService).watch();
      events.next(new NavigationStart(1, '/'));
      TestBed.tick();
      expect(shell.isConnected).toBeTrue();
      events.next(event);
      expect(shell.isConnected).toBeTrue();
      TestBed.tick();
      expect(shell.isConnected).toBeFalse();
      expect(root.inert).toBeFalse();
      expect(root.hasAttribute('aria-hidden')).toBeFalse();
      const laterShell = shell.cloneNode(true) as HTMLElement;
      document.body.prepend(laterShell);
      events.next(new NavigationEnd(2, '/drivers', '/drivers'));
      TestBed.tick();
      expect(laterShell.isConnected).toBeTrue();
      laterShell.remove();
    });
  }
});
