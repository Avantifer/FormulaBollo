import { ImageVariantsDirective } from '../../../shared/directives/image-variants.directive';
import { CacheService } from '../../../shared/services/cache.service';
import { PageTitleStrategy } from '../../../shared/services/page-title.strategy';
import { ChangeDetectionStrategy, ChangeDetectorRef, Component, computed, effect, inject, signal, ViewChild, AfterViewInit, OnDestroy } from '@angular/core';
import { CommonModule } from '@angular/common';
import { RaceDatePipe } from '../../../shared/pipes/raceDate.pipe';
import { ActivatedRoute, NavigationEnd, Router, RouterLink } from '@angular/router';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { catchError, EMPTY, filter, Subscription } from 'rxjs';
import { SkeletonModule } from 'primeng/skeleton';
import { SelectSeasonsComponent } from '../../../shared/components/select-seasons/select-seasons.component';
import { SelectRacesComponent } from '../../../shared/components/select-races/select-races.component';
import { Season } from '../../../shared/models/season';
import { Race } from '../../../shared/models/race';
import { Driver } from '../../../shared/models/driver';
import { Result } from '../../../shared/models/result';
import { ResultTeam } from '../../../shared/models/resultTeam';
import { Penalty } from '../../../shared/models/penalty';
import { ResultApiService } from '../../../shared/services/api/result-api.service';
import { PenaltiesApiService } from '../../../shared/services/api/penalties-api.service';
import { MessageInfoService } from '../../../shared/services/toastInfo.service';
import { ImageService } from '../../../shared/services/image.service';
import { UtilsService } from '../../../shared/services/utils.service';
import { SpaceToUnderscorePipe } from '../../../shared/pipes/spaceToUnderscore.pipe';
import { ERROR_PENALTY_FETCH, ERROR_RESULT_FETCH } from '../../constants';

type ResultsTab = 'Pilotos' | 'Equipos' | 'Penalizaciones';

@Component({
  selector: 'app-results',
  imports: [ImageVariantsDirective, CommonModule, RaceDatePipe, RouterLink, SkeletonModule, SpaceToUnderscorePipe, SelectSeasonsComponent, SelectRacesComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './results.component.html',
  styleUrl: './results.component.scss'
})
export class ResultsComponent implements AfterViewInit, OnDestroy {
  private readonly cache = inject(CacheService);
  private readonly pageTitle = inject(PageTitleStrategy);
  @ViewChild(SelectRacesComponent) selectRacesComponent!: SelectRacesComponent;
  @ViewChild(SelectSeasonsComponent) selectSeasonComponent!: SelectSeasonsComponent;

  private readonly messageInfoService = inject(MessageInfoService);
  private readonly resultApiService = inject(ResultApiService);
  private readonly penaltiesApiService = inject(PenaltiesApiService);
  private readonly activatedRoute = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly cdr = inject(ChangeDetectorRef);
  protected readonly imageService = inject(ImageService);
  protected readonly utilsService = inject(UtilsService);
  protected initialSeasonNumber = Number(this.activatedRoute.snapshot.paramMap.get('season'));
  private initialRaceName = (this.activatedRoute.snapshot.paramMap.get('name') ?? '').replaceAll('_', ' ');
  protected seasonSelected = new Season(this.initialSeasonNumber, 'Temporada ' + this.initialSeasonNumber, this.initialSeasonNumber);
  protected raceSelected?: Race;
  protected readonly tabs: ResultsTab[] = ['Pilotos', 'Equipos', 'Penalizaciones'];
  protected readonly activeTab = signal<ResultsTab>('Pilotos');
  protected readonly penalties = signal<Penalty[]>([]);
  protected readonly resultsDrivers = signal<Result[]>([]);
  protected readonly resultsTeams = signal<ResultTeam[]>([]);
  protected readonly raceLoading = computed(() => !this.viewReady() || this.selectRacesComponent.loading());
  protected readonly raceError = computed(() => this.viewReady() && this.selectRacesComponent.loadError());
  protected readonly driversError = signal(false);
  protected readonly teamsError = signal(false);
  protected readonly penaltiesError = signal(false);
  protected readonly loading = signal(false);
  protected readonly teamsLoading = signal(false);
  protected readonly penaltiesLoading = signal(false);
  protected readonly keyDrivers = computed(() => [
    { label: 'Ganador', result: this.resultsDrivers().find(result => result.position?.positionNumber === 1) },
    { label: 'Pole', result: this.resultsDrivers().find(result => result.pole === 1) },
    { label: 'Vuelta Rápida', result: this.resultsDrivers().find(result => result.fastlap === 1) }
  ]);
  protected readonly severities = [
    { name: 'Grave', label: 'Graves', description: 'Penalizaciones severas que afectan significativamente.' },
    { name: 'Leve', label: 'Leves', description: 'Penalizaciones moderadas por infracciones importantes.' },
    { name: 'Aviso', label: 'Aviso', description: 'Penalizaciones menores por infracciones leves.' }
  ];
  protected readonly driverSeverities = computed(() => {
    const values = new Map<number, string>();
    for (const severity of [...this.severities].reverse()) {
      for (const penalty of this.penalties()) {
        if (penalty.penaltySeverity.severity === severity.name) values.set(penalty.driver.id, severity.name);
      }
    }
    return values;
  });
  private readonly viewReady = signal(false);
  private initialized = false;
  private loadedRaceKey?: string;
  private teamsRequested = false;
  private driversRequest?: Subscription;
  private teamsRequest?: Subscription;
  private penaltiesRequest?: Subscription;

  constructor() {
    this.router.events.pipe(filter(event => event instanceof NavigationEnd), takeUntilDestroyed()).subscribe(() => {
      if (!this.viewReady()) return;
      const params = this.activatedRoute.snapshot.paramMap;
      const number = Number(params.get('season'));
      const name = (params.get('name') ?? '').replaceAll('_', ' ');
      if (number === this.initialSeasonNumber && name === this.initialRaceName) return;
      this.initialSeasonNumber = number;
      this.initialRaceName = name;
      // Selector navigation has already loaded this race. Other URLs must be validated again.
      if (this.raceSelected?.name.toLowerCase() === name.toLowerCase() && this.seasonSelected.number === number) return;
      this.onRaceChange(undefined);
      this.initialized = false;
      this.seasonSelected = new Season(number, 'Temporada ' + number, number);
      this.initializeRouteRace();
      this.cdr.markForCheck();
    });
    effect(() => {
      if (this.viewReady()) this.initializeRouteRace();
    });
  }

  ngAfterViewInit(): void {
    const selectedSeason = this.selectSeasonComponent.seasons().find(season => season.number === this.initialSeasonNumber)
      ?? this.seasonSelected;
    this.selectSeasonComponent.seasonForm.get('season')!.setValue(selectedSeason);
    this.cdr.detectChanges();
    this.initializeRouteRace();
    this.viewReady.set(true);
    this.cdr.detectChanges();
  }

  private initializeRouteRace(): void {
    const races = this.selectRacesComponent.races();
    if (this.initialized || this.selectRacesComponent.loading() || this.selectRacesComponent.loadError()) return;
    if (this.selectRacesComponent.loadedSeasonNumber() !== this.initialSeasonNumber) return;
    const race = races.find(race => race.name.toLowerCase() === this.initialRaceName.toLowerCase()
      && race.season.number === this.initialSeasonNumber);
    if (!race) {
      this.initialized = true;
      this.messageInfoService.showWarn('No se encontró la carrera en esa temporada.');
      void this.router.navigate(['/results'], { replaceUrl: true });
      return;
    }
    this.selectRacesComponent.racesForm.get('race')!.setValue(race, { emitEvent: false });
    this.initialized = true;
    this.raceSelected = race;
    this.pageTitle.setLoadedPage('results', this.initialRaceName, race.name, race.season.number);
    this.getResults();
    this.cdr.markForCheck();
  }

  onSeasonChange(season: Season): void {
    if (!this.initialized && season.number !== this.initialSeasonNumber) return;
    if (this.seasonSelected.number !== season.number) {
      this.driversRequest?.unsubscribe();
      this.teamsRequest?.unsubscribe();
      this.penaltiesRequest?.unsubscribe();
      this.loading.set(true);
      this.teamsLoading.set(true);
      this.penaltiesLoading.set(true);
      this.driversError.set(false);
      this.teamsError.set(false);
      this.penaltiesError.set(false);
    }
    this.seasonSelected = season;
  }

  onRaceChange(race: Race | undefined): void {
    if (!this.initialized) return;
    this.raceSelected = race;
    if (!race) {
      this.driversRequest?.unsubscribe();
      this.teamsRequest?.unsubscribe();
      this.penaltiesRequest?.unsubscribe();
      this.driversError.set(false);
      this.teamsError.set(false);
      this.penaltiesError.set(false);
      this.resultsDrivers.set([]);
      this.resultsTeams.set([]);
      this.penalties.set([]);
      this.loading.set(false);
      this.teamsLoading.set(false);
      this.penaltiesLoading.set(false);
      this.loadedRaceKey = undefined;
      this.teamsRequested = false;
      return;
    }
    if (this.loadedRaceKey !== this.seasonSelected.number + '/' + race.id) this.getResults();
    this.updateUrl();
  }

  private updateUrl(): void {
    if (!this.initialized || !this.raceSelected) return;
    this.pageTitle.setLoadedPage('results', this.raceSelected.name, this.raceSelected.name, this.seasonSelected.number);
    const name = this.utilsService.spaceToUnderScore(this.raceSelected.name);
    const params = this.activatedRoute.snapshot.paramMap;
    if (params.get('name') === name && Number(params.get('season')) === this.seasonSelected.number) return;
    void this.router.navigate(['/results', name, this.seasonSelected.number], { replaceUrl: true });
  }

  selectTab(tab: ResultsTab): void {
    this.activeTab.set(tab);
    if (tab === 'Equipos' && this.raceSelected && !this.teamsRequested) this.getResultsTeams();
  }

  protected retry(tab: ResultsTab): void {
    if (this.raceError()) {
      this.selectRacesComponent.obtainAllRaces();
    } else if (tab === 'Pilotos') {
      this.getResults();
    } else if (tab === 'Equipos') {
      this.getResultsTeams();
    } else {
      this.getPenalties();
    }
  }

  protected onTabKeydown(event: KeyboardEvent, index: number): void {
    let next: number;
    switch (event.key) {
      case 'ArrowRight': next = (index + 1) % this.tabs.length; break;
      case 'ArrowLeft': next = (index + this.tabs.length - 1) % this.tabs.length; break;
      case 'Home': next = 0; break;
      case 'End': next = this.tabs.length - 1; break;
      default: return;
    }
    event.preventDefault();
    this.selectTab(this.tabs[next]);
    const tablist = (event.currentTarget as HTMLElement).parentElement!;
    tablist.querySelectorAll<HTMLButtonElement>('[role="tab"]')[next].focus();
  }

  protected getRacePoints(result: Result): number | 'DNF' | 'DNF +1' {
    if (result.position === null) return result.fastlap === 1 ? 'DNF +1' : 'DNF';
    return result.position.points + (result.fastlap ?? 0);
  }

  protected isVacantDriver(driver: Driver): boolean {
    return /^vacante\d*$/i.test(driver.name);
  }

  protected driverInitials(name: string): string {
    const words = name.trim().split(/\s+/);
    return (words[0].charAt(0) + (words.length > 1 ? words.at(-1)!.charAt(0) : words[0].charAt(1))).toUpperCase();
  }

  getResults(): void {
    if (!this.raceSelected) return;
    const raceId = this.raceSelected.id;
    this.driversRequest?.unsubscribe();
    this.teamsRequest?.unsubscribe();
    this.penaltiesRequest?.unsubscribe();
    this.loadedRaceKey = this.seasonSelected.number + '/' + this.raceSelected.id;
    this.teamsRequested = false;
    this.loading.set(true);
    this.driversError.set(false);
    this.teamsError.set(false);
    this.teamsLoading.set(false);
    this.driversRequest = this.cache.refreshOnPublish(() => this.resultApiService.getAllResultsPerRacePilots(raceId)).pipe(
      catchError(error => {
        this.messageInfoService.showError(ERROR_RESULT_FETCH, error);
        console.error(error);
        this.driversError.set(true);
        this.loading.set(false);
        return EMPTY;
      })
    ).subscribe(results => {
      this.resultsDrivers.set(results);
      this.loading.set(false);
    });
    if (this.activeTab() === 'Equipos') this.getResultsTeams();
    this.getPenalties();
  }

  private getResultsTeams(): void {
    this.teamsRequest?.unsubscribe();
    this.teamsRequested = true;
    this.teamsLoading.set(true);
    this.teamsError.set(false);
    this.teamsRequest = this.cache.refreshOnPublish(() => this.resultApiService.getAllResultsPerRaceTeams(this.raceSelected!.id)).pipe(
      catchError(error => {
        this.messageInfoService.showError(ERROR_RESULT_FETCH, error);
        console.error(error);
        this.teamsError.set(true);
        this.teamsLoading.set(false);
        return EMPTY;
      })
    ).subscribe(results => {
      this.resultsTeams.set(results);
      this.teamsLoading.set(false);
    });
  }

  getPenalties(): void {
    if (!this.raceSelected) return;
    const raceId = this.raceSelected.id;
    this.penaltiesRequest?.unsubscribe();
    this.penaltiesLoading.set(true);
    this.penaltiesError.set(false);
    this.penaltiesRequest = this.cache.refreshOnPublish(() => this.penaltiesApiService.getPenaltiesByRace(raceId)).pipe(
      catchError(error => {
        this.messageInfoService.showError(ERROR_PENALTY_FETCH, error);
        console.error(error);
        this.penaltiesError.set(true);
        this.penaltiesLoading.set(false);
        return EMPTY;
      })
    ).subscribe(penalties => {
      this.penalties.set(penalties);
      this.penaltiesLoading.set(false);
    });
  }

  ngOnDestroy(): void {
    this.driversRequest?.unsubscribe();
    this.teamsRequest?.unsubscribe();
    this.penaltiesRequest?.unsubscribe();
  }
}
