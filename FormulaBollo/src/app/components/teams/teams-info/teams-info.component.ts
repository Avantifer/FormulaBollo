import { ImageVariantsDirective } from '../../../../shared/directives/image-variants.directive';
import { CacheService } from '../../../../shared/services/cache.service';
import { ChangeDetectionStrategy, Component, computed, inject, signal, OnInit, OnDestroy } from '@angular/core';
import { NgTemplateOutlet } from '@angular/common';
import { RaceDatePipe } from '../../../../shared/pipes/raceDate.pipe';
import { ActivatedRoute, Router, RouterModule } from '@angular/router';
import { catchError, distinctUntilChanged, EMPTY, map, of, repeat, Subject, Subscription, switchMap, takeUntil } from 'rxjs';
import { SelectSeasonsComponent } from '../../../../shared/components/select-seasons/select-seasons.component';
import { Season } from '../../../../shared/models/season';
import { TeamInfo } from '../../../../shared/models/teamInfo';
import { TeamWithDrivers } from '../../../../shared/models/teamWithDrivers';
import { DriverPoints } from '../../../../shared/models/driverPoints';
import { Result } from '../../../../shared/models/result';
import { TeamApiService } from '../../../../shared/services/api/team-api.service';
import { DriverApiService } from '../../../../shared/services/api/driver-api.service';
import { ResultApiService } from '../../../../shared/services/api/result-api.service';
import { ImageService } from '../../../../shared/services/image.service';
import { normalizeRouteName, UtilsService } from '../../../../shared/services/utils.service';
import { PageTitleStrategy } from '../../../../shared/services/page-title.strategy';
import { SpaceToUnderscorePipe } from '../../../../shared/pipes/spaceToUnderscore.pipe';
import { ERROR_DRIVER_FETCH, ERROR_TEAM_INFO_FETCH } from '../../../constants';
import { isVacantDriver } from '../../drivers/drivers-ranking/drivers-ranking.component';

@Component({
  selector: 'app-teams-info',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ImageVariantsDirective, RouterModule, RaceDatePipe, NgTemplateOutlet, SpaceToUnderscorePipe, SelectSeasonsComponent],
  templateUrl: './teams-info.component.html',
  styleUrl: './teams-info.component.scss'
})
export class TeamsInfoComponent implements OnInit, OnDestroy {
  private readonly cache = inject(CacheService);
  protected readonly activatedRoute = inject(ActivatedRoute);
  protected readonly imageService = inject(ImageService);
  protected readonly utilsService = inject(UtilsService);
  protected readonly router = inject(Router);
  private readonly pageTitle = inject(PageTitleStrategy);
  private readonly teamApiService = inject(TeamApiService);
  private readonly driverApiService = inject(DriverApiService);
  private readonly resultApiService = inject(ResultApiService);

  protected teamName = normalizeRouteName(this.activatedRoute.snapshot.paramMap.get('name')!);
  protected initialSeasonNumber?: number;
  protected readonly selectedSeasonNumber = signal(0);
  protected readonly loadError = signal<string | null>(null);
  protected readonly teamInfo = signal<TeamInfo | undefined>(undefined);
  protected readonly drivers = signal<DriverPoints[]>([]);
  protected readonly driversLoading = signal(false);
  protected readonly sortedDrivers = computed(() => [...this.drivers()].sort((a, b) =>
    b.totalPoints - a.totalPoints || (isVacantDriver(a.driver) || isVacantDriver(b.driver)
      ? 0 : (a.rank ?? 1) - (b.rank ?? 1))));
  protected readonly isVacantDriver = isVacantDriver;
  protected readonly driverStandings = computed(() => {
    const drivers = this.sortedDrivers();
    const maximum = Math.max(0, ...drivers.map(point => point.totalPoints));
    return drivers.map(point => ({
      ...point,
      position: isVacantDriver(point.driver) ? null : point.rank ?? 1,
      share: maximum > 0 ? point.totalPoints / maximum * 100 : 0
    }));
  });
  private readonly standings = signal<TeamWithDrivers[]>([]);
  protected readonly standingsError = signal(false);
  protected readonly championshipPosition = computed(() => {
    const team = this.teamInfo()?.team;
    const standings = this.standings();
    if (!this.selectedSeasonNumber() || !team || !standings.some(point => point.totalPoints > 0)) return undefined;
    const point = standings.find(point => point.team.id === team.id || point.team.name === team.name);
    return point ? {
      position: point.rank ?? 1,
      total: standings.length,
      tied: standings.filter(other => other.rank === point.rank).length > 1
    } : undefined;
  });
  protected readonly teamStatsArray = signal<Array<{ icon: string; key: string; value: number | string }>>([]);
  private readonly destroy$ = new Subject<void>();
  private infoSubscription?: Subscription;
  private driversSubscription?: Subscription;
  private standingsSubscription?: Subscription;

  ngOnInit(): void {
    this.activatedRoute.params.pipe(
      map(params => normalizeRouteName(params['name'])),
      distinctUntilChanged(),
      takeUntil(this.destroy$)
    ).subscribe(name => {
      this.infoSubscription?.unsubscribe();
      this.driversSubscription?.unsubscribe();
      this.standingsSubscription?.unsubscribe();
      this.teamName = name;
      const season = this.activatedRoute.snapshot.queryParamMap?.get('season');
      const number = season && /^\d+$/.test(season) ? Number(season) : Number.NaN;
      this.initialSeasonNumber = Number.isSafeInteger(number) ? number : undefined;
      this.selectedSeasonNumber.set(this.initialSeasonNumber ?? 0);
      this.teamInfo.set(undefined);
      this.drivers.set([]);
      this.driversLoading.set(false);
      this.standings.set([]);
      this.standingsError.set(false);
      this.loadError.set(null);
    });
  }

  protected onSeasonChange(newSeason: Season): void {
    const seasonNumber = newSeason?.number ?? 0;
    this.infoSubscription?.unsubscribe();
    this.driversSubscription?.unsubscribe();
    this.standingsSubscription?.unsubscribe();
    this.driversLoading.set(true);
    this.selectedSeasonNumber.set(seasonNumber);
    this.standings.set([]);
    this.standingsError.set(false);
    this.loadError.set(null);
    this.infoSubscription = this.cache.refreshOnPublish(() => this.teamApiService.getInfoTeamByName(this.teamName, seasonNumber)).pipe(
      takeUntil(this.destroy$),
      catchError(error => {
        this.loadError.set(ERROR_TEAM_INFO_FETCH);
        return this.utilsService.handleError<TeamInfo>(ERROR_TEAM_INFO_FETCH, error);
      })
    ).subscribe(info => {
      this.teamInfo.set(info);
      this.pageTitle.setLoadedPage('teams', this.teamName, info.team.name, seasonNumber);
      this._mapTeamStats(info);
    });
    this.driversSubscription = this.cache.refreshOnPublish(() =>
      this.driverApiService.getDriversByTeamName(this.teamName, seasonNumber).pipe(
        switchMap(drivers => drivers.length
          ? this.resultApiService.getSpecificDriversPoints(seasonNumber, drivers.map(driver => driver.id))
          : of([]))
      )
    ).pipe(
      takeUntil(this.destroy$),
      catchError(error => {
        this.driversLoading.set(false);
        this.loadError.set(ERROR_DRIVER_FETCH);
        return this.utilsService.handleError<DriverPoints[]>(ERROR_DRIVER_FETCH, error, []);
      })
    ).subscribe(drivers => {
      this.drivers.set(drivers);
      this.driversLoading.set(false);
    });
    if (seasonNumber) {
      this.standingsSubscription = this.cache.refreshOnPublish(() => this.teamApiService.getllTeamsWithDrivers(seasonNumber)).pipe(
        catchError(error => {
          if (this.standingsError()) {
            console.error(error);
            return EMPTY;
          }
          this.standingsError.set(true);
          if (!this.loadError()) this.loadError.set('No se pudo cargar el puesto en el campeonato');
          return this.utilsService.handleError<TeamWithDrivers[]>('No se pudo cargar el puesto en el campeonato', error);
        }),
        // A first-load failure must still allow the next publication to reload the view.
        repeat({ delay: () => this.cache.screenDataOutdated$ }),
        takeUntil(this.destroy$)
      ).subscribe(standings => {
        this.standingsError.set(false);
        if (this.loadError() === 'No se pudo cargar el puesto en el campeonato') this.loadError.set(null);
        this.standings.set(standings);
      });
    }
    void this.router.navigate([], {
      relativeTo: this.activatedRoute,
      queryParams: { season: seasonNumber || null },
      queryParamsHandling: 'merge',
      replaceUrl: true
    });
  }

  protected retry(): void {
    this.onSeasonChange(new Season(0, '', this.selectedSeasonNumber()));
  }

  private _mapTeamStats(info: TeamInfo): void {
    this.teamStatsArray.set([
      { icon: 'pi pi-chart-bar', key: 'Puntos Totales', value: info.totalPoints },
      { icon: 'pi pi-trophy', key: 'Victorias', value: info.victories },
      { icon: 'pi pi-star', key: 'Podios', value: info.podiums },
      { icon: 'pi pi-flag', key: 'Poles', value: info.poles },
      { icon: 'pi pi-bolt', key: 'Vueltas Rápidas', value: info.fastlaps },
      { icon: 'pi pi-percentage', key: 'Posición Media', value: info.averagePosition?.toLocaleString('es-ES', { minimumFractionDigits: 2, maximumFractionDigits: 2 }) ?? '–' },
      { icon: 'pi pi-calendar', key: 'Carreras Terminadas', value: info.racesFinished },
      { icon: 'pi pi-exclamation-triangle', key: 'Penalizaciones', value: info.penalties },
      { icon: 'pi pi-chart-line', key: 'Mejor posición', value: info.bestPosition === 99 ? '–' : info.bestPosition ?? '–' },
      { icon: 'pi pi-shield', key: 'Constructores', value: info.constructors }
    ]);
  }

  protected driverInitials(name: string): string {
    const words = name.trim().split(/\s+/);
    return (words.length > 1 ? words[0][0] + words.at(-1)![0] : name.slice(0, 2)).toUpperCase();
  }

  protected getBestPosition(results: Result[]): number | null {
    const position = results.reduce<Result['position'] | null>(
      (best, result) => this.utilsService.whichPositionIsBetter(best, result.position), null
    )?.positionNumber ?? 99;
    return position === 99 ? null : position;
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
  }
}
