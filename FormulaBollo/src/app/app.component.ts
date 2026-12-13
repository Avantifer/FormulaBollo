import { CacheApiService } from './../shared/services/api/cache-api.service';
import { CacheService } from './../shared/services/cache.service';
import { ChangeDetectionStrategy, afterNextRender, Component, ElementRef, inject, Injector, OnInit, OnDestroy, signal, viewChild } from '@angular/core';
import { NavigationEnd, Router, RouterModule } from '@angular/router';
import { HeaderComponent } from "../shared/components/header/header.component";
import { ToastModule } from 'primeng/toast';
import { WebSocketService } from '../shared/services/websocket.service';
import { catchError, EMPTY, filter, fromEvent, merge, of, Subscription, switchMap } from 'rxjs';
import { FooterComponent } from "../shared/components/footer/footer.component";
import { SeasonBootstrapService } from '../shared/services/season-bootstrap.service';
@Component({
  changeDetection: ChangeDetectionStrategy.OnPush,
  selector: 'app-root',
  templateUrl: './app.component.html',
  styleUrl: './app.component.scss',
  imports: [
    RouterModule,
    ToastModule,
    HeaderComponent,
    FooterComponent
  ]
})
export class AppComponent implements OnInit, OnDestroy {
  readonly seasonBootstrap = inject(SeasonBootstrapService);
  private readonly webSocketService: WebSocketService = inject(WebSocketService);
  readonly cacheService: CacheService = inject(CacheService);
  private readonly cacheApiService: CacheApiService = inject(CacheApiService);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private readonly mainContent = viewChild.required<ElementRef<HTMLElement>>('mainContent');
  readonly pageAnnouncement = signal('');
  private previousPath?: string;

  private messageSubscription$: Subscription = new Subscription();

  retrySeason(): void {
    this.messageSubscription$.add(this.seasonBootstrap.load().subscribe());
  }

  skipToContent(event: Event): void {
    event.preventDefault();
    const main = this.mainContent().nativeElement;
    main.focus({ preventScroll: true });
    main.scrollIntoView();
  }

  ngOnInit(): void {
    this.messageSubscription$.add(this.router.events.pipe(
      filter((event): event is NavigationEnd => event instanceof NavigationEnd)
    ).subscribe(event => {
      const path = event.urlAfterRedirects.split(/[?#]/)[0].replace(/;[^/]*/g, '');
      const previousPath = this.previousPath;
      this.previousPath = path;
      if (previousPath === undefined || previousPath === path) return;

      // Clear first so consecutive pages with the same title are announced again.
      this.pageAnnouncement.set('');
      // NavigationEnd precedes both the title update and the lazy view's render.
      afterNextRender(() => {
        this.pageAnnouncement.set(document.title);
        const main = this.mainContent().nativeElement;
        const focused = document.activeElement;
        if (this.router.parseUrl(event.urlAfterRedirects).fragment !== null
          || (focused !== main && main.contains(focused))) return;
        main.focus({ preventScroll: true });
      }, { injector: this.injector });
    }));

    const visible$ = fromEvent(document, 'visibilitychange').pipe(filter(() => document.visibilityState === 'visible'));
    this.messageSubscription$.add(merge(of(undefined), this.webSocketService.connected$, visible$).pipe(
      switchMap(() => this.cacheApiService.getCache().pipe(
        catchError(() => {
          this.cacheService.reportVersionCheckFailure();
          return EMPTY;
        })
      ))
    ).subscribe(version => this.cacheService.updateVersion(version)));

    this.messageSubscription$.add(this.webSocketService.getMessages().subscribe(version => this.cacheService.updateVersion(version)));
  }

  ngOnDestroy(): void {
    this.messageSubscription$.unsubscribe();
    this.webSocketService.closeConnection();
  }
}

