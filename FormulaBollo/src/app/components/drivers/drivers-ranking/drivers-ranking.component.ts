import { ImageVariantsDirective } from '../../../../shared/directives/image-variants.directive';
import { CacheService } from '../../../../shared/services/cache.service';
import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { SkeletonModule } from 'primeng/skeleton';
import { catchError, delay, map, of, switchMap, tap } from 'rxjs';
import { environment } from '../../../../environments/environment';
import { DriverPoints } from '../../../../shared/models/driverPoints';
import { Driver } from '../../../../shared/models/driver';
import { Season } from '../../../../shared/models/season';
import { DriverApiService } from '../../../../shared/services/api/driver-api.service';
import { ResultApiService } from '../../../../shared/services/api/result-api.service';
import { ImageService } from '../../../../shared/services/image.service';
import { UtilsService } from '../../../../shared/services/utils.service';
import { SpaceToUnderscorePipe } from '../../../../shared/pipes/spaceToUnderscore.pipe';

export function pointMetrics(points: number, leaderPoints: number, isLeader: boolean): { percentage: number; gap: string } {
  return {
    percentage: leaderPoints > 0 ? Math.min(100, Math.max(0, points / leaderPoints * 100)) : 0,
    gap: isLeader ? '' : '-' + Math.max(0, leaderPoints - points)
  };
}

export function isVacantDriver(driver: Driver): boolean {
  return /^vacante\d*$/i.test(driver.name);
}

export function driverPosition(driver: DriverPoints): number {
  return driver.rank ?? 1;
}

@Component({
  selector: 'app-drivers-ranking',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ImageVariantsDirective, RouterLink, SkeletonModule, SpaceToUnderscorePipe],
  templateUrl: './drivers-ranking.component.html',
  styleUrl: './drivers-ranking.component.scss'
})
export class DriversRankingComponent {
  private readonly cache = inject(CacheService);
  readonly season = input<Season>(environment.seasonActual);
  readonly selectedTeams = input<string[]>([]);
  readonly pendingSeason = input(false);
  private readonly resultsApi = inject(ResultApiService);
  private readonly driversApi = inject(DriverApiService);
  protected readonly imageService = inject(ImageService);
  protected readonly utilsService = inject(UtilsService);
  private readonly standings = signal<DriverPoints[]>([]);
  protected readonly isLoading = signal(true);
  protected readonly loadError = signal(false);
  private readonly retryCount = signal(0);

  retry(): void { this.retryCount.update(count => count + 1); }
  protected readonly skeletonRows = Array.from({ length: 20 });
  private readonly realStandings = computed(() => this.standings().filter(point => !isVacantDriver(point.driver)));
  protected readonly vacancies = computed(() => this.standings().filter(point => isVacantDriver(point.driver) && this.matchesTeam(point)));
  protected readonly rows = computed(() => {
    const standings = this.realStandings();
    const leader = standings.reduce((maximum, point) => Math.max(maximum, point.totalPoints), 0);
    return standings.map(point => ({
      ...point,
      position: driverPosition(point),
      tied: standings.filter(other => other.rank === point.rank).length > 1,
      ...pointMetrics(point.totalPoints, leader, point.totalPoints === leader)
    })).filter(point => this.matchesTeam(point));
  });

  private matchesTeam(point: DriverPoints): boolean {
    const teams = this.selectedTeams();
    return !teams.length || teams.includes('Todos los equipos') || teams.includes(point.driver.team.name);
  }

  constructor() {
    effect(onCleanup => {
      const season = this.season();
      this.retryCount();
      this.loadError.set(false);
      this.isLoading.set(true);
      this.standings.set([]);
      if (this.pendingSeason()) return;
      const subscription = this.cache.refreshOnPublish(refresh => this.resultsApi.getAllDriverPoints(season.number).pipe(
        delay(100),
        switchMap(points => points.length ? of(points) : this.driversApi.getAllDrivers(season.number).pipe(
          map(drivers => drivers.map(driver => ({ driver, rank: 1, totalPoints: 0, positionChange: 'SAME', positionChangeAmount: 0 })))
        )),
        tap(() => this.loadError.set(false)),
        catchError(error => {
          if (refresh) throw error;
          this.loadError.set(true);
          return of([]);
        })
      )).subscribe(points => {
        this.standings.set(points);
        this.isLoading.set(false);
      });
      onCleanup(() => subscription.unsubscribe());
    });
  }
}
