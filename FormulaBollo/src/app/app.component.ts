import { CacheApiService } from './../shared/services/api/cache-api.service';
import { CacheService } from './../shared/services/cache.service';
import { Component, inject, OnInit, OnDestroy } from '@angular/core';
import { RouterModule } from '@angular/router';
import { HeaderComponent } from "../shared/components/header/header.component";
import { ToastModule } from 'primeng/toast';
import { WebSocketService } from '../shared/services/websocket.service';
import { catchError, EMPTY, filter, fromEvent, merge, of, Subscription, switchMap } from 'rxjs';
import { FooterComponent } from "../shared/components/footer/footer.component";
import { SeasonBootstrapService } from '../shared/services/season-bootstrap.service';
@Component({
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
  private readonly cacheService: CacheService = inject(CacheService);
  private readonly cacheApiService: CacheApiService = inject(CacheApiService);

  private messageSubscription$: Subscription = new Subscription();

  retrySeason(): void {
    const wasConfirmed = this.seasonBootstrap.confirmed();
    this.messageSubscription$.add(this.seasonBootstrap.load().subscribe(() => {
      if (!wasConfirmed && this.seasonBootstrap.confirmed()) this.reloadPage();
    }));
  }

  reloadPage(): void {
    window.location.reload();
  }

  ngOnInit(): void {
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

