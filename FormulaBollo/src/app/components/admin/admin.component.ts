import { toSignal } from '@angular/core/rxjs-interop';
import { MenuModule } from 'primeng/menu';
import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { ButtonModule } from 'primeng/button';
import { DividerModule } from 'primeng/divider';
import { MenuItem } from 'primeng/api';
import { Router, RouterModule } from '@angular/router';
import { SeasonBootstrapService } from '../../../shared/services/season-bootstrap.service';

@Component({
  changeDetection: ChangeDetectionStrategy.OnPush,
  selector: 'app-admin',
  imports: [
    ButtonModule,
    DividerModule,
    MenuModule,
    RouterModule
  ],
  templateUrl: './admin.component.html',
  styleUrl: './admin.component.scss'
})
export class AdminComponent {
  readonly seasonBootstrap = inject(SeasonBootstrapService);
  private readonly router: Router = inject(Router);

  readonly items: MenuItem[] =  [
    {
      items: [
        { label: 'Resultados', icon: 'pi pi-list', routerLink: 'results' },
        { label: 'Precios Fantasy', icon: 'pi pi-dollar', routerLink: 'prices' },
        { label: 'Penalizaciones', icon: 'pi pi-exclamation-triangle', routerLink: 'penalties' },
        { label: 'Sprints', icon: 'pi pi-calendar', routerLink: 'sprints' }
      ]
    }
  ];

  private readonly navigation = toSignal(this.router.events);
  isAdminMenuOpen: boolean = true;

  isActive(routerLink: string) {
    this.navigation();
    return this.router.url.includes(routerLink);
  }
}
