import { readCssToken } from '../../../../shared/helpers/css-token';
import { ImageVariantsDirective } from '../../../../shared/directives/image-variants.directive';
import { afterNextRender, ChangeDetectionStrategy, Component, computed, effect, HostListener, inject, Injector, OnDestroy, signal, Signal, untracked } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router } from '@angular/router';
import { ChartData } from 'chart.js';
import { DialogModule } from 'primeng/dialog';
import { SkeletonModule } from 'primeng/skeleton';
import { catchError, defaultIfEmpty, finalize, forkJoin, lastValueFrom, map, Observable, of, Subject, Subscription, takeUntil } from 'rxjs';
import { teamMarkColors, ERROR_PRICE_FETCH, ERROR_RACE_FETCH, getLineChartOptions } from '../../../constants';
import { environment } from '../../../../environments/environment';
import { SelectRacesComponent } from '../../../../shared/components/select-races/select-races.component';
import { FantasyElection } from '../../../../shared/models/fantasyElection';
import { FantasyPricesDriver } from '../../../../shared/models/fantasyPricesDriver';
import { FantasyPricesTeam } from '../../../../shared/models/fantasyPricesTeam';
import { Race } from '../../../../shared/models/race';
import { SpaceToUnderscorePipe } from '../../../../shared/pipes/spaceToUnderscore.pipe';
import { FantasyApiService } from '../../../../shared/services/api/fantasy-api.service';
import { RaceApiService } from '../../../../shared/services/api/race-api.service';
import { ImageService } from '../../../../shared/services/image.service';
import { CandidatePickerView, FantasyCandidatePickerComponent } from './fantasy-candidate-picker.component';
import { FantasyTeamChartComponent } from './fantasy-team-chart.component';
import { ChartView } from './fantasy-team-chart.models';
import { BAND_OPTIONS, buildCandidateRows, CandidateRow, candidateImage, candidateTeamName } from './fantasy-candidates.helpers';
import { ThemeService } from '../../../../shared/services/theme.service';
import { UtilsService } from '../../../../shared/services/utils.service';
import { MessageInfoService } from '../../../../shared/services/toastInfo.service';
import { AccountApiService } from '../../../../shared/services/api/account-api.service';
import { AuthJWTService } from '../../../../shared/services/authJWT.service';
import { SeasonBootstrapService } from '../../../../shared/services/season-bootstrap.service';
import { FantasyPasswordFieldComponent } from '../fantasy-password-field/fantasy-password-field.component';
import {
  bandCounts, Candidate, candidateName, emptySlots, emptyTeam, FANTASY_BUDGET, formatDeparture, formatMoney,
  isDriver, nextEmptySlot, nextSlot, PriceBand, remainingBudget, SAVE_BLOCK_MESSAGE,
  SAVE_DEADLINE_HOURS, saveBlock, SlotRef, SortKey, teamCost, TeamState
} from './fantasy-team.helpers';

export interface TeamSlotView {
  ref: SlotRef;
  label: string;
  active: boolean;
  filled: boolean;
  name: string;
  detail: string;
  image: string;
  teamName: string;
  price: number | null;
  chooseLabel: string;
  borderClass: string;
}

interface SeriesEntry {
  race: Race;
  points?: number;
  price?: number;
}

@Component({
  selector: 'app-fantasy-team',
  imports: [ImageVariantsDirective, FantasyTeamChartComponent, FantasyCandidatePickerComponent, DialogModule, SkeletonModule, SelectRacesComponent, SpaceToUnderscorePipe, ReactiveFormsModule, FantasyPasswordFieldComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './fantasy-team.component.html',
  styleUrl: './fantasy-team.component.scss'
})
export class FantasyTeamComponent implements OnDestroy {
  private readonly fantasyApiService: FantasyApiService = inject(FantasyApiService);
  private readonly raceApiService: RaceApiService = inject(RaceApiService);
  private readonly themeService: ThemeService = inject(ThemeService);
  protected readonly utilsService: UtilsService = inject(UtilsService);
  protected readonly imageService: ImageService = inject(ImageService);
  private readonly messageInfoService = inject(MessageInfoService);
  private readonly accountApi = inject(AccountApiService);
  private readonly auth = inject(AuthJWTService);
  private readonly seasonBootstrap = inject(SeasonBootstrapService);
  private readonly renderedSeason = environment.seasonActual;
  private readonly router = inject(Router);
  private readonly sessionToken = localStorage.getItem('auth');
  private sessionStale = false;
  readonly canDeleteAccount = !!this.sessionToken && !this.auth.checkAdmin(this.sessionToken);
  readonly emailConfirmed = signal<boolean | null>(null);
  readonly accountLoadError = signal(false);
  readonly resendPending = signal(false);
  readonly resendMessage = signal('');
  readonly resendError = signal('');
  readonly deleteDialogOpen = signal(false);
  readonly deleting = signal(false);
  readonly deleteError = signal('');
  readonly deleteAccountForm = new FormGroup({
    currentPassword: new FormControl('', { nonNullable: true, validators: Validators.required })
  });
  readonly currentPassword = this.deleteAccountForm.controls.currentPassword;
  readonly currentPasswordValue = toSignal(this.currentPassword.valueChanges, { initialValue: '' });
  private deleteOpener: HTMLElement | null = null;

  readonly electionStatusError = signal(false);
  readonly electionEnabled = toSignal(this.fantasyApiService.getElectionStatus().pipe(
    map(status => status?.enabled === true),
    catchError(error => {
      this.electionStatusError.set(true);
      return this.utilsService.handleError<boolean | null>('No se pudo comprobar si Fantasy está disponible', error, null);
    }),
    defaultIfEmpty(false)
  ), { initialValue: null });
  readonly saving = signal(false);
  readonly budget = FANTASY_BUDGET;
  readonly deadlineHours = SAVE_DEADLINE_HOURS;
  readonly bandOptions = BAND_OPTIONS;
  protected readonly formatMoney = formatMoney;

  readonly lineChartOptions = computed(() => getLineChartOptions(this.themeService.isDarkTheme(), false));

  readonly isLastRace = computed(() => {
    const last = this.lastRace();
    const race = this.selectedRace();
    return !last || !race || race.id === last.id;
  });
  private readonly selectedRace = signal<Race | undefined>(undefined);

  get raceSelected(): Race | undefined {
    return this.selectedRace();
  }

  set raceSelected(race: Race | undefined) {
    this.selectedRace.set(race);
  }

  readonly fantasyPricesDrivers = signal<FantasyPricesDriver[]>([]);
  readonly fantasyPricesTeams = signal<FantasyPricesTeam[]>([]);
  readonly team = signal<TeamState>(emptyTeam());
  private readonly draftElection = signal<FantasyElection | undefined>(undefined);
  private readonly draftTouched = signal(false);
  private draftRaceId: number | undefined;
  readonly savedElection = signal<FantasyElection | undefined>(undefined);
  readonly savedState = signal<'loading' | 'ready' | 'none' | 'error'>('loading');
  readonly draftLoadError = signal(false);
  readonly announcement = signal('');
  readonly active = signal<SlotRef | null>({ kind: 'driver', index: 0 });

  readonly query = signal('');
  readonly band = signal<PriceBand | 'all'>('all');
  readonly sortKey = signal<SortKey>('points');
  readonly descending = signal(true);
  readonly chart = signal<ChartView | null>(null);

  private readonly destroy$: Subject<void> = new Subject<void>();
  private loadedRaceId: number | undefined;
  private electionRequest: Subscription | undefined;
  private chartOpener: HTMLElement | null = null;
  private readonly injector = inject(Injector);
  private readonly lastRace: Signal<Race | undefined> = toSignal(this.raceApiService.getActualRace(environment.seasonActual.id)
    .pipe(catchError(error => this.utilsService.handleError<Race>(ERROR_RACE_FETCH, error))));

  readonly cost = computed(() => teamCost(this.team()));
  readonly remaining = computed(() => remainingBudget(this.team()));
  readonly missing = computed(() => emptySlots(this.team()));
  readonly missingText = computed(() => {
    const names = this.missing().map(slot => this.slotLabel(slot));
    if (!names.length) return '';
    const list = names.length > 1 ? names.slice(0, -1).join(', ') + ' y ' + names.at(-1) : names[0];
    return 'Faltan ' + list + '.';
  });
  private readonly blockTick = signal(0);
  readonly block = computed(() => {
    this.blockTick();
    if (!this.seasonBootstrap.confirmed()) return 'season';
    if (this.electionEnabled() === null) return this.electionStatusError() ? 'unavailable' : 'checking';
    return saveBlock(this.electionEnabled() === true, this.team(), this.raceSelected?.dateStart, new Date());
  });
  readonly blockMessage = computed(() => {
    const block = this.block();
    if (block === 'season') return 'Es necesario confirmar la temporada actual antes de guardar.';
    if (block === 'unavailable') return 'No se pudo comprobar si Fantasy está disponible';
    if (block === 'checking') return 'Comprobando si Fantasy está disponible';
    return block ? SAVE_BLOCK_MESSAGE[block] : null;
  });
  readonly departure = computed(() => this.raceSelected?.dateStart ? formatDeparture(this.raceSelected.dateStart) : '');

  readonly slots = computed<TeamSlotView[]>(() => {
    const active = this.isLastRace() ? this.active() : null;
    const election = this.savedElection();
    const refs: SlotRef[] = [
      { kind: 'driver', index: 0 }, { kind: 'driver', index: 1 }, { kind: 'driver', index: 2 },
      { kind: 'team', index: 0 }, { kind: 'team', index: 1 }
    ];
    return refs.map(ref => {
      const base = {
        ref, label: this.slotLabel(ref), active: !!active && active.kind === ref.kind && active.index === ref.index,
        chooseLabel: ref.kind === 'driver' ? 'Elegir piloto' : 'Elegir equipo'
      };
      if (!this.isLastRace()) {
        const driver = ref.kind === 'driver' ? [election?.driverOne, election?.driverTwo, election?.driverThree][ref.index] : undefined;
        const team = ref.kind === 'team' ? [election?.teamOne, election?.teamTwo][ref.index] : undefined;
        return {
          ...base, filled: !!(driver ?? team), price: null,
          borderClass: this.slotBorderClass(false, !!(driver ?? team)),
          name: (driver?.name ?? team?.name ?? '').trim(), detail: driver?.team?.name ?? '',
          image: driver?.driverImage ?? team?.carImage ?? '', teamName: driver?.team?.name ?? team?.name ?? ''
        };
      }
      const item = ref.kind === 'driver' ? this.team().drivers[ref.index] : this.team().teams[ref.index];
      return {
        ...base, filled: !!item, price: item?.price ?? null,
        borderClass: this.slotBorderClass(base.active, !!item),
        name: item ? candidateName(item) : '', detail: item && isDriver(item) ? item.driver.team.name : '',
        image: item ? candidateImage(item) : '', teamName: item ? candidateTeamName(item) : ''
      };
    });
  });

  readonly segments = computed(() => {
    const total = Math.max(this.cost(), FANTASY_BUDGET);
    return this.slots().filter(slot => slot.filled && slot.price).map(slot => ({
      key: slot.label, name: slot.name, teamName: slot.teamName, width: slot.price! / total * 100
    }));
  });

  readonly pool = computed<Candidate[]>(() => this.active()?.kind === 'team' ? this.fantasyPricesTeams() : this.fantasyPricesDrivers());
  readonly counts = computed(() => bandCounts(this.pool()));
  readonly rows = computed<CandidateRow[]>(() => {
    const slot = this.active();
    if (!slot || !this.isLastRace()) return [];
    return buildCandidateRows({
      slot, team: this.team(), drivers: this.fantasyPricesDrivers(), teams: this.fantasyPricesTeams(),
      query: this.query(), band: this.band(), sortKey: this.sortKey(), descending: this.descending(), panelTitle: this.panelTitle()
    });
  });

  readonly activeSlot = computed(() => this.slots().find(slot => slot.active));
  readonly panelTitle = computed(() => {
    const slot = this.active();
    if (!slot) return '';
    const action = this.activeSlot()?.filled ? 'Cambiar ' : 'Elegir ';
    return action + this.slotLabel(slot);
  });
  readonly nextLabel = computed(() => {
    const slot = this.active();
    if (!slot || this.activeSlot()?.filled) return '';
    const others = this.missing().filter(item => item.kind !== slot.kind || item.index !== slot.index);
    const after = nextSlot(others, slot);
    return after ? this.slotLabel(after) : '';
  });
  readonly averagePerSlot = computed(() => this.missing().length ? this.remaining() / this.missing().length : 0);
  readonly pickerView = computed<CandidatePickerView | null>(() => {
    const slot = this.active();
    if (!slot) return null;
    return {
      slot, title: this.panelTitle(), slotLabel: this.slotLabel(slot), current: this.activeSlot(),
      nextLabel: this.nextLabel(), poolSize: this.pool().length, missingCount: this.missing().length,
      remaining: this.remaining(), averagePerSlot: this.averagePerSlot(), counts: this.counts(), rows: this.rows()
    };
  });
  readonly saveDescription = computed(() => this.emailConfirmed() === false
    ? 'save-reason email-confirmation-notice' : 'save-reason');

  private slotBorderClass(active: boolean, filled: boolean): string {
    if (active) return 'border-2 border-fantasy';
    return filled ? 'border-rule' : 'border-2 border-dashed border-ink-soft bg-panel-alt';
  }

  constructor() {
    if (this.sessionToken) {
      this.accountApi.me(this.sessionToken).pipe(
        takeUntil(this.destroy$), catchError(error => {
          this.accountLoadError.set(true);
          return this.utilsService.handleError<null>('No se pudo comprobar si tu correo está confirmado', error, null);
        })
      ).subscribe(profile => this.emailConfirmed.set(typeof profile?.emailConfirmed === 'boolean' ? profile.emailConfirmed : null));
    }
    effect(() => {
      const last = this.lastRace();
      if (last && !untracked(() => this.raceSelected)) this.raceSelected = last;
    });
    effect(() => {
      const race = this.selectedRace();
      const last = this.lastRace();
      if (!race || !last) return;
      untracked(() => race.id === last.id ? this.ensurePrices() : this.loadSavedElection(race));
    });
    effect(() => {
      const last = this.lastRace();
      if (this.electionEnabled() !== true || !last || this.selectedRace()?.id !== last.id) return;
      untracked(() => this.loadDraftElection(last));
    });
    effect(() => {
      const election = this.draftElection();
      const drivers = this.fantasyPricesDrivers();
      const teams = this.fantasyPricesTeams();
      if (!election || this.draftTouched()) return;
      this.team.set({
        drivers: [election.driverOne, election.driverTwo, election.driverThree]
          .map(pick => drivers.find(price => price.driver.id === pick?.id)),
        teams: [election.teamOne, election.teamTwo]
          .map(pick => teams.find(price => price.team.id === pick?.id))
      });
    });
  }

  private checkSession(): boolean {
    if (this.sessionStale) return false;
    if (localStorage.getItem('auth') === this.sessionToken) return true;
    this.sessionStale = true;
    this.destroy$.next();
    this.messageInfoService.showWarn('La sesión ha cambiado en otra pestaña. Vuelve a entrar en Fantasy.');
    void this.router.navigate(['/fantasy']);
    return false;
  }

  @HostListener('window:storage', ['$event'])
  onStorage(event: StorageEvent): void {
    if ((event.key === 'auth' || event.key === null)
        && (event.storageArea === null || event.storageArea === localStorage)) this.checkSession();
  }

  saveTeam(): void {
    if (!this.seasonBootstrap.confirmed() || this.renderedSeason.id !== environment.seasonActual.id
      || this.renderedSeason.number !== environment.seasonActual.number) return;
    if (!this.checkSession()) return;
    const race = this.raceSelected;
    if (this.emailConfirmed() === false || this.saving() || !this.isLastRace() || !race) return;
    const block = saveBlock(this.electionEnabled() === true, this.team(), race.dateStart, new Date());
    if (block) {
      if (block === 'late') this.blockTick.update(tick => tick + 1);
      return;
    }
    const { drivers, teams } = this.team();
    this.saving.set(true);
    this.fantasyApiService.saveFantasyElection({
      race: { id: race.id },
      driverOne: { id: drivers[0]!.driver.id },
      driverTwo: { id: drivers[1]!.driver.id },
      driverThree: { id: drivers[2]!.driver.id },
      teamOne: { id: teams[0]!.team.id },
      teamTwo: { id: teams[1]!.team.id }
    }).pipe(takeUntil(this.destroy$), finalize(() => this.saving.set(false))).subscribe({
      next: message => {
        this.messageInfoService.showSuccess(message);
        this.announcement.set(message);
      },
      error: error => {
        if (error.status === 401) return;
        const message = typeof error.error === 'string' && error.error
          ? error.error : error.error?.message ?? 'No se ha podido guardar tu equipo';
        this.messageInfoService.showError(message, error);
        this.announcement.set(message);
      }
    });
  }

  resendConfirmation(): void {
    if (!this.checkSession() || !this.sessionToken || this.resendPending()) return;
    this.resendPending.set(true);
    this.resendMessage.set('');
    this.resendError.set('');
    this.accountApi.resendConfirmation(this.sessionToken).pipe(
      takeUntil(this.destroy$), finalize(() => this.resendPending.set(false))
    ).subscribe({
        next: message => {
          if (!this.checkSession()) return;
          this.resendMessage.set(message);
          this.accountApi.me(this.sessionToken!).pipe(
            takeUntil(this.destroy$), catchError(() => of(null))
          ).subscribe(profile => {
            if (typeof profile?.emailConfirmed === 'boolean') this.emailConfirmed.set(profile.emailConfirmed);
          });
        },
        error: error => {
          if (error.status === 503 && typeof error.error === 'string' && error.error) {
            this.resendError.set(error.error);
            return;
          }
          this.resendError.set(error.status === 429
            ? 'Espera unos minutos antes de pedir otro correo.' : 'No se ha podido enviar el correo. Vuelve a intentarlo.');
        }
    });
  }

  openDeleteAccount(): void {
    if (!this.checkSession() || !this.canDeleteAccount || this.deleting()) return;
    this.deleteOpener = document.activeElement instanceof HTMLElement ? document.activeElement : null;
    this.currentPassword.reset('');
    this.deleteError.set('');
    this.deleteDialogOpen.set(true);
    afterNextRender(() => this.focusDeletePassword(), { injector: this.injector });
  }

  focusDeletePassword(): void {
    document.getElementById('delete-account-password')?.focus();
  }

  cancelDeleteAccount(): void {
    if (this.deleting()) return;
    this.deleteDialogOpen.set(false);
    this.currentPassword.reset('');
    this.deleteError.set('');
    const opener = this.deleteOpener;
    this.deleteOpener = null;
    afterNextRender(() => opener?.focus(), { injector: this.injector });
  }

  deleteAccount(): void {
    if (!this.checkSession()) return;
    this.currentPassword.markAsTouched();
    if (!this.canDeleteAccount || !this.sessionToken || !this.deleteDialogOpen() || this.currentPassword.invalid || this.deleting()) return;
    this.deleting.set(true);
    this.deleteError.set('');
    const password = this.currentPassword.value;
    this.currentPassword.disable();
    this.accountApi.deleteAccount(password, this.sessionToken).pipe(
      takeUntil(this.destroy$), finalize(() => { this.deleting.set(false); this.currentPassword.enable(); })
    ).subscribe({
      next: () => {
        if (!this.checkSession()) return;
        this.deleteDialogOpen.set(false);
        this.currentPassword.reset('');
        this.auth.clearSession();
        this.messageInfoService.showSuccess('Cuenta eliminada');
        void this.router.navigate(['/fantasy']);
      },
      error: error => {
        const messages: Record<number, string> = {
          400: 'La contraseña no es correcta',
          403: 'Las cuentas de administrador no se pueden eliminar desde aquí',
          429: 'Demasiados intentos, espera unos minutos'
        };
        this.deleteError.set(messages[error.status] ?? 'No se ha podido eliminar la cuenta. Vuelve a intentarlo.');
        afterNextRender(() => this.focusDeletePassword(), { injector: this.injector });
      }
    });
  }

  private loadDraftElection(race: Race): void {
    if (!this.checkSession() || this.draftRaceId === race.id) return;
    this.draftRaceId = race.id;
    this.fantasyApiService.getFantasyElection(race.id).pipe(
      takeUntil(this.destroy$)
    ).subscribe({
      next: election => {
        this.draftLoadError.set(false);
        this.draftElection.set(election || undefined);
      },
      error: error => this.draftLoadError.set(error.status !== 401)
    });
  }

  retryElection(): void {
    const race = this.raceSelected;
    if (!race) return;
    if (this.isLastRace()) {
      this.draftRaceId = undefined;
      this.loadDraftElection(race);
    } else {
      this.loadSavedElection(race);
    }
  }

  slotLabel(slot: SlotRef): string {
    return (slot.kind === 'driver' ? 'Piloto ' : 'Equipo ') + (slot.index + 1);
  }

  activate(slot: SlotRef): void {
    if (!this.isLastRace()) return;
    this.active.set(slot);
    this.query.set('');
    this.band.set('all');
  }

  remove(slot: SlotRef): void {
    this.draftTouched.set(true);
    const previous = (slot.kind === 'driver' ? this.team().drivers[slot.index] : this.team().teams[slot.index]);
    this.team.update(state => ({
      drivers: state.drivers.map((item, index) => slot.kind === 'driver' && index === slot.index ? undefined : item),
      teams: state.teams.map((item, index) => slot.kind === 'team' && index === slot.index ? undefined : item)
    }));
    this.announcement.set(previous ? 'Quitado ' + candidateName(previous) + ' de ' + this.slotLabel(slot) + '.' : '');
    this.activate(slot);
    this.focusSlot(slot);
  }

  private focusSlot(slot: SlotRef): void {
    afterNextRender(() => document.getElementById('slot-' + slot.kind + '-' + slot.index)?.focus(), { injector: this.injector });
  }

  choose(row: CandidateRow): void {
    const slot = this.active();
    if (!slot || !this.isLastRace() || row.state === 'in-team' || row.state === 'no-fit') return;
    this.draftTouched.set(true);
    const next: TeamState = {
      drivers: this.team().drivers.map((item, index) => slot.kind === 'driver' && index === slot.index ? row.item as FantasyPricesDriver : item),
      teams: this.team().teams.map((item, index) => slot.kind === 'team' && index === slot.index ? row.item as FantasyPricesTeam : item)
    };
    const wasFilled = !!(slot.kind === 'driver' ? this.team().drivers[slot.index] : this.team().teams[slot.index]);
    this.team.set(next);
    this.announcement.set('Añadido ' + row.name + ' en ' + this.slotLabel(slot) + '. Te quedan ' + formatMoney(remainingBudget(next)) + '.');
    const target = wasFilled ? slot : nextEmptySlot(next, slot) ?? slot;
    this.active.set(target);
    this.query.set('');
    this.band.set('all');
    this.focusSlot(target);
  }

  sortBy(key: SortKey): void {
    if (this.sortKey() === key) {
      this.descending.update(value => !value);
    } else {
      this.sortKey.set(key);
      this.descending.set(key !== 'name');
    }
  }

  private ensurePrices(): void {
    const race = this.raceSelected;
    if (!race || this.loadedRaceId === race.id) return;
    this.loadedRaceId = race.id;
    void this.getDriversTeamPrices();
  }

  async getDriversTeamPrices(): Promise<void> {
    const raceId = this.raceSelected!.id;
    const prices = await lastValueFrom(forkJoin({
      drivers: this.fantasyApiService.getAllPricesDriver(raceId).pipe(
        catchError(error => this.utilsService.handleError<FantasyPricesDriver[]>(ERROR_PRICE_FETCH, error, []))
      ),
      teams: this.fantasyApiService.getAllPricesTeam(raceId).pipe(
        catchError(error => this.utilsService.handleError<FantasyPricesTeam[]>(ERROR_PRICE_FETCH, error, []))
      )
    }).pipe(takeUntil(this.destroy$)), { defaultValue: undefined });
    if (!prices) return;
    this.fantasyPricesDrivers.set(prices.drivers);
    this.fantasyPricesTeams.set(prices.teams);
  }

  onRaceChange(newRace: Race): void {
    if (newRace) this.raceSelected = newRace;
  }

  private loadSavedElection(race: Race): void {
    if (!this.checkSession()) return;
    this.electionRequest?.unsubscribe();
    this.savedElection.set(undefined);
    this.savedState.set('loading');
    this.electionRequest = this.fantasyApiService.getFantasyElection(race.id).pipe(
      takeUntil(this.destroy$),
      defaultIfEmpty(undefined)
    ).subscribe({
      next: election => {
        if (this.selectedRace()?.id !== race.id) return;
        const picks = election ? [election.driverOne, election.driverTwo, election.driverThree, election.teamOne, election.teamTwo] : [];
        this.savedElection.set(election ?? undefined);
        this.savedState.set(picks.some(Boolean) ? 'ready' : 'none');
      },
      error: error => {
        if (this.selectedRace()?.id === race.id) this.savedState.set(error.status === 401 ? 'none' : 'error');
      }
    });
  }

  openChart(item: Candidate): void {
    this.chartOpener = document.activeElement instanceof HTMLElement ? document.activeElement : null;
    this.chart.set({ item, tab: 'points', loading: true, points: null, prices: null, best: 0, average: 0, start: 0, max: 0 });
    const points$: Observable<SeriesEntry[]> = isDriver(item) ? this.fantasyApiService.getDriverPoints(item.driver.id) : this.fantasyApiService.getTeamPoints(item.team.id);
    const prices$: Observable<SeriesEntry[]> = isDriver(item) ? this.fantasyApiService.getDriverPrices(item.driver.id) : this.fantasyApiService.getTeamPrices(item.team.id);
    const color = teamMarkColors(this.themeService.isDarkTheme())[candidateTeamName(item)] || readCssToken('chart-neutral');
    const build = (entries: SeriesEntry[], value: (entry: SeriesEntry) => number): ChartData<'line'> => ({
      labels: entries.map(entry => entry.race.name),
      datasets: [{
        data: entries.map(value), borderColor: color, backgroundColor: color, pointBackgroundColor: color, pointBorderColor: '#fff',
        pointBorderWidth: 2, fill: false, tension: 0.3, pointRadius: 4, pointHoverRadius: 6
      }]
    });
    const safe = (request: Observable<SeriesEntry[]>) => request.pipe(
      takeUntil(this.destroy$),
      catchError(error => this.utilsService.handleError<SeriesEntry[]>(ERROR_PRICE_FETCH, error, []))
    );
    forkJoin({ points: safe(points$), prices: safe(prices$) }).subscribe(({ points, prices }) => {
      const current = this.chart();
      if (!current || current.item !== item) return;
      this.chart.set({
        ...current,
        loading: false,
        points: points.length ? build(points, entry => entry.points!) : null,
        prices: prices.length ? build(prices, entry => Number.parseFloat(entry.price!.toFixed(2))) : null,
        best: points.length ? Math.max(...points.map(entry => entry.points!)) : 0,
        average: points.length ? points.reduce((total, entry) => total + entry.points!, 0) / points.length : 0,
        start: prices.length ? prices[0].price! : 0,
        max: prices.length ? Math.max(...prices.map(entry => entry.price!)) : 0
      });
    });
  }

  onTabKey(event: KeyboardEvent, current: 'points' | 'prices'): void {
    if (!['ArrowLeft', 'ArrowRight', 'Home', 'End'].includes(event.key)) return;
    event.preventDefault();
    let next: 'points' | 'prices';
    if (event.key === 'Home') next = 'points';
    else if (event.key === 'End') next = 'prices';
    else next = current === 'points' ? 'prices' : 'points';
    this.chartTab(next);
    afterNextRender(() => document.getElementById('chart-tab-' + next)?.focus(), { injector: this.injector });
  }

  setSort(key: SortKey): void {
    this.sortKey.set(key);
    this.descending.set(key !== 'name');
  }

  flipOrder(): void {
    this.descending.update(value => !value);
  }

  chartTab(tab: 'points' | 'prices'): void {
    this.chart.update(current => current ? { ...current, tab } : current);
  }

  @HostListener('document:keydown.escape')
  closeChart(): void {
    if (!this.chart()) return;
    this.chart.set(null);
    const opener = this.chartOpener;
    this.chartOpener = null;
    afterNextRender(() => opener?.focus(), { injector: this.injector });
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
  }
}
