import { CacheService } from '../../services/cache.service';
import { Subscription } from 'rxjs';
import { ChangeDetectionStrategy, Component, EventEmitter, inject, input, Input, Output, SimpleChanges, signal, WritableSignal, OnInit, OnChanges, OnDestroy } from '@angular/core';
import { Season } from '../../models/season';
import { FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';
import { environment } from '../../../environments/environment';
import { SelectModule } from 'primeng/select';
import { SeasonApiService } from '../../services/api/season-api.service';
import { Router } from '@angular/router';
import { MessageInfoService } from '../../services/toastInfo.service';
import { ERROR_DRIVER_NAME_NOT_FOUND, ERROR_TEAM_NAME_NOT_FOUND } from '../../../app/constants';

@Component({
  changeDetection: ChangeDetectionStrategy.OnPush,
    selector: 'select-seasons',
    imports: [ReactiveFormsModule, SelectModule],
    templateUrl: './select-seasons.component.html'
})
export class SelectSeasonsComponent implements OnInit, OnChanges, OnDestroy {
  private readonly cache = inject(CacheService);
  private readonly seasonApiService: SeasonApiService = inject(SeasonApiService);
  private readonly router: Router = inject(Router);
  private readonly messageInfoService: MessageInfoService = inject(MessageInfoService);

  @Output() seasonChanged = new EventEmitter<Season>();
  @Input() driverName!: string;
  @Input() teamName!: string;
  @Input() statistics!: string;
  @Input() fantasy: boolean = false; 
  readonly variant = input<'default' | 'select' | 'pill' | 'row' | 'tabs'>('default');
  readonly initialSeasonNumber = input<number>();
  readonly labelId = input<string>();

  public readonly seasons: WritableSignal<Season[]> = signal<Season[]>([]);
  public readonly loadError = signal<string | null>(null);

  public seasonForm: FormGroup = new FormGroup({
    season: new FormControl(environment.seasonActual),
  });

  private initialized = false;
  private loadSubscription?: Subscription;
  private selectionSubscription?: Subscription;

  protected readonly selectedSeason = signal<Season | null>(environment.seasonActual);

  constructor() {
    // Model writes with emitEvent: false still update the selection rendered by OnPush.
    (this.seasonForm.get('season') as FormControl<Season | null>)
      .registerOnChange((value: Season | null) => this.selectedSeason.set(value));
  }

  ngOnInit(): void {
    this.initialized = true;
    this.selectionSubscription = this.seasonForm.get('season')!.valueChanges.subscribe(season => {
      this.selectedSeason.set(season);
      if (season) this.seasonChanged.emit(season);
    });
    this.loadSeasons();
  }

  ngOnChanges(_changes: SimpleChanges): void {
    if (this.initialized) this.loadSeasons();
  }

  protected loadSeasons(): void {
    this.loadSubscription?.unsubscribe();
    this.loadError.set(null);
    if (this.driverName !== undefined && !this.driverName) {
      void this.router.navigate(['/not-found'], { skipLocationChange: true });
      this.messageInfoService.showError(ERROR_DRIVER_NAME_NOT_FOUND, '');
      return;
    }
    if (this.teamName !== undefined && !this.teamName) {
      void this.router.navigate(['/not-found'], { skipLocationChange: true });
      this.messageInfoService.showError(ERROR_TEAM_NAME_NOT_FOUND, '');
      return;
    }
    const includeTotal = !!this.driverName || !!this.teamName || this.statistics === 'general';
    let loaded = false;
    this.loadSubscription = this.cache.refreshOnPublish(() => this.driverName
      ? this.seasonApiService.getSeasonByDriverName(this.driverName)
      : this.teamName
        ? this.seasonApiService.getSeasonByTeamName(this.teamName)
        : this.fantasy
          ? this.seasonApiService.getSeasonOfFantasy()
          : this.seasonApiService.getSeasons()).subscribe({
      next: seasons => {
        if (!seasons.length && (this.driverName || this.teamName)) {
          void this.router.navigate(['/not-found'], { skipLocationChange: true });
          this.messageInfoService.showError(this.driverName ? ERROR_DRIVER_NAME_NOT_FOUND : ERROR_TEAM_NAME_NOT_FOUND, '');
          return;
        }
        const options = includeTotal ? [new Season(0, 'Total', 0), ...seasons] : seasons;
        this.seasons.set(options);
        const current = this.seasonForm.get('season')!.value as Season | null;
        const selection = (loaded ? options.find(season => season.number === current?.number) : undefined)
          ?? options.find(season => season.number === this.initialSeasonNumber())
          ?? (includeTotal ? options[0] : options.at(-1));
        this.seasonForm.get('season')!.setValue(selection ?? null, { emitEvent: false });
        if (selection && (!loaded || selection.number !== current?.number)) this.seasonChanged.emit(selection);
        loaded = true;
      },
      error: error => {
        this.loadError.set('No se pudieron cargar las temporadas');
        this.messageInfoService.showError('No se pudieron cargar las temporadas', error);
      }
    });
  }

  ngOnDestroy(): void {
    this.loadSubscription?.unsubscribe();
    this.selectionSubscription?.unsubscribe();
  }
}
