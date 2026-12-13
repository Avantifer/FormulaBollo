import { CacheService } from '../../services/cache.service';
import { UtilsService } from './../../services/utils.service';
import { ChangeDetectionStrategy, Component, EventEmitter, inject, input, Output, InputSignal, effect, Input, signal, WritableSignal, untracked, OnInit, OnDestroy } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';
import { SelectModule } from 'primeng/select';
import { Race } from '../../models/race';
import { RaceApiService } from '../../services/api/race-api.service';
import { ERROR_RACE_FETCH } from '../../../app/constants';
import { Season } from '../../models/season';
import { MessageInfoService } from '../../services/toastInfo.service';
import { environment } from '../../../environments/environment';
import { catchError, Subscription } from 'rxjs';

@Component({
  changeDetection: ChangeDetectionStrategy.OnPush,
    selector: 'select-races',
    imports: [ReactiveFormsModule, SelectModule],
    templateUrl: './select-races.component.html'
})
export class SelectRacesComponent implements OnInit, OnDestroy {
  @Input() invalid = false;
  @Input() describedBy: string | undefined;

  private readonly cache = inject(CacheService);
  private readonly raceService: RaceApiService = inject(RaceApiService);
  private readonly messageInfoService: MessageInfoService = inject(MessageInfoService);
  private readonly utilsService: UtilsService = inject(UtilsService);
  @Output() raceChanged = new EventEmitter<Race>();
  
  @Input() fantasy: boolean = false;
  @Input() fantasyTeam: boolean = false;

  readonly refreshOnPublish = input(true);
  readonly loading = signal(true);
  readonly loadError = signal(false);
  readonly loadedSeasonNumber = signal<number | undefined>(undefined);
  private loadSubscription?: Subscription;
  private selectionSubscription?: Subscription;

  readonly season: InputSignal<Season> = input(environment.seasonActual);
  readonly raceOptions = input<Race[] | undefined>();
  readonly labelId = input<string>();
  public readonly races: WritableSignal<Race[]> = signal<Race[]>([]);
  public racesForm: FormGroup = new FormGroup({
    race: new FormControl()
  });

  protected readonly selectedRace = signal<Race | null>(null);
  constructor() {
    // Model writes with emitEvent: false still update the selection rendered by OnPush.
    (this.racesForm.get('race') as FormControl<Race | null>)
      .registerOnChange((value: Race | null) => this.selectedRace.set(value));

    effect(onCleanup => {
      onCleanup(() => this.loadSubscription?.unsubscribe());
      const currentSeason = this.season();
      const options = this.raceOptions();
      this.refreshOnPublish();

      if (options !== undefined) {
        this.setRaceOptions(options);
        return;
      }

      if (currentSeason && !this.fantasyTeam) {
        this.obtainAllRaces();
      } else if (currentSeason && this.fantasyTeam) {
        this.racesFinishedAndActual();
      }
    });
  }

  ngOnInit(): void {
    this.changeRaceListener();
  }

  changeRaceListener(): void {
    this.selectionSubscription = this.racesForm.get('race')?.valueChanges
      .subscribe((newRace) => {
        this.selectedRace.set(newRace);
        this.raceChanged.emit(newRace);
      });
  }

  racesFinishedAndActual(): void {
    this.loadSubscription?.unsubscribe();
    this.loading.set(true);
    this.loadSubscription = this.raceService.getAllRacesFinishedAndActual(this.season().number)
      .pipe(
        catchError((error) => {
          this.loading.set(false);
          return this.utilsService.handleError<Race[]>(ERROR_RACE_FETCH, error)
        })
      )
      .subscribe((races: Race[]) => {
        this.loading.set(false);
        this.races.set(races);
        if (races.length > 0) {
          this.racesForm.get('race')?.setValue(races[races.length - 1]);
        }
      });
  }

  obtainAllRaces(): void {
    this.loadSubscription?.unsubscribe();
    this.loading.set(true);
    this.loadError.set(false);
    const season = this.season().number;
    const request = () => this.raceService.getAllRaces(season);
    this.loadSubscription = (this.refreshOnPublish() ? this.cache.refreshOnPublish(request) : request())
    .pipe(
      catchError((error) => {
        this.loading.set(false);
        this.loadError.set(true);
        return this.utilsService.handleError<Race[]>(ERROR_RACE_FETCH, error)
      })
    )
    .subscribe((races: Race[]) => {
        this.setRaceOptions(races);
      }); 
  }

  ngOnDestroy(): void {
    this.loadSubscription?.unsubscribe();
    this.selectionSubscription?.unsubscribe();
  }

  private setRaceOptions(races: Race[]): void {
    this.loadedSeasonNumber.set(this.season().number);
    this.loading.set(false);
    this.loadError.set(false);
    const total = new Race(0, 'Total', '', '', new Date(), this.season(), 0);
    const options = this.fantasy ? [total, ...races.filter(race => race.id !== 0)] : races;
    this.races.set(options);
    const current = this.racesForm.get('race')?.value as Race | undefined;
    const selected = options.find(race => race.id === current?.id)
      ?? options.find(race => race.name === current?.name) ?? options[0];
    untracked(() => this.racesForm.get('race')?.setValue(selected, { emitEvent: current === null || selected?.id !== current?.id }));
  }
}
