import { Position } from './../../../../shared/models/position';
import { ChangeDetectionStrategy, ChangeDetectorRef, Component, computed, HostListener, inject, signal, viewChild, WritableSignal, OnInit, OnDestroy } from '@angular/core';
import { UnsavedChangesDialogComponent } from '../../../../shared/components/unsaved-changes-dialog/unsaved-changes-dialog.component';
import { SelectRacesComponent } from '../../../../shared/components/select-races/select-races.component';
import { Season } from '../../../../shared/models/season';
import { environment } from '../../../../environments/environment';
import { DatePicker } from 'primeng/datepicker';

import { Race } from '../../../../shared/models/race';
import { RaceDate, serializeRaceDate } from '../../../../shared/helpers/race-time';
import { FormsModule, ReactiveFormsModule } from '@angular/forms';
import { SelectDriversComponent } from '../../../../shared/components/select-drivers/select-drivers.component';
import { Driver } from '../../../../shared/models/driver';
import { ButtonModule } from 'primeng/button';
import { ResultApiService } from '../../../../shared/services/api/result-api.service';
import { Result } from '../../../../shared/models/result';
import { catchError, defer, EMPTY, finalize, map, Observable, retry, Subject, switchMap, takeUntil, tap } from 'rxjs';
import { MessageInfoService } from '../../../../shared/services/toastInfo.service';
import { ERROR_RESULT_FETCH } from '../../../constants';
import { DividerModule } from 'primeng/divider';
import { Router } from '@angular/router';
import { SprintApiService } from '../../../../shared/services/api/sprint-api.service';
import { Sprint } from '../../../../shared/models/sprint';
import { RaceApiService } from '../../../../shared/services/api/race-api.service';
import { DialogModule } from 'primeng/dialog';
import { CacheService } from '../../../../shared/services/cache.service';
import { HttpResponse } from '@angular/common/http';
import { confirmSelectionChange } from '../../../../shared/helpers/confirm-selection-change';

@Component({
  selector: 'app-admin-results',
  imports: [
    FormsModule,
    ReactiveFormsModule,
    DatePicker,
    SelectRacesComponent,
    SelectDriversComponent,
    DividerModule,
    DialogModule,
    UnsavedChangesDialogComponent,
    ButtonModule
],
  templateUrl: './admin-results.component.html',
  styleUrl: './admin-results.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class AdminResultsComponent implements OnInit, OnDestroy {

  private readonly changeDetector = inject(ChangeDetectorRef);
  private readonly resultApiService: ResultApiService = inject(ResultApiService);
  private readonly messageInfoService: MessageInfoService = inject(MessageInfoService);
  private readonly router: Router = inject(Router);
  private readonly sprintApiService: SprintApiService = inject(SprintApiService);
  private readonly raceApiService: RaceApiService = inject(RaceApiService);
  private readonly cacheService = inject(CacheService);
  private readonly raceSelector = viewChild(SelectRacesComponent);
  private readonly unsavedChanges = viewChild(UnsavedChangesDialogComponent);
  private raceGeneration = 0;
  private resultsVersion = '';
  readonly reloadMessage = signal('');
  
  actualSeason: Season = environment.seasonActual;
  private pickerDate: Date | undefined;
  // Keep the loaded text separate: a local Date normalizes nonexistent browser times.
  private raceDateToSave: RaceDate | undefined;
  get raceDate(): Date | undefined {
    return this.pickerDate;
  }
  set raceDate(value: Date | null | undefined) {
    this.changeDetector.markForCheck();
    this.pickerDate = value ?? undefined;
    this.raceDateToSave = value ?? undefined;
  }
  raceSelected: Race | undefined;
  get deleteTarget(): string {
    const season = this.raceSelected?.season;
    return `la ${this.isSprint ? 'prueba sprint' : 'carrera'} de ${this.raceSelected?.name} (${season?.name}${season?.year ? ' · ' + season.year : ''})`;
  }

  readonly results: WritableSignal<Result[]> = signal<Result[]>([]);
  readonly sprints: WritableSignal<Sprint[]> = signal<Sprint[]>([]);
  driversSelected: (Driver | null)[] = new Array(20).fill(null);
  retiredDrivers: (Driver | null)[] = [];
  private readonly positions = new Map<number, Position>();
  private isNewRace = true;
  private selectedSprint = false;

  readonly submitted = signal(false);
  readonly fastlapDriver: WritableSignal<Driver | undefined> = signal<Driver | undefined>(undefined);
  readonly poleDriver: WritableSignal<Driver | undefined> = signal<Driver | undefined>(undefined);
  isSprint: boolean = false;
  readonly visible: WritableSignal<boolean> = signal(false);
  readonly isLoading = signal(false);
  readonly isSaving = signal(false);
  private readonly loadedRaceId = signal<number | undefined>(undefined);
  readonly canSave = computed(() => {
    const loadedRaceId = this.loadedRaceId();
    return loadedRaceId !== undefined && loadedRaceId === this.raceSelected?.id
      && !this.isLoading() && !this.isSaving();
  });

  private readonly destroy$: Subject<void> = new Subject<void>();
  private readonly raceChanges$ = new Subject<{ raceId: number; sprint: boolean }>();
  private baseline = this.snapshot();

  constructor() {
    this.raceChanges$.pipe(
      switchMap(({ raceId, sprint }) => {
        const request$ = this.loadStoredRows(raceId, sprint);
        return request$.pipe(
          retry(1),
          map(response => ({ raceId, sprint, response })),
          catchError(error => {
            this.isLoading.set(false);
            this.messageInfoService.showError(ERROR_RESULT_FETCH, error);
            console.error(error);
            return EMPTY;
          }),
        );
      }),
      takeUntil(this.destroy$),
    ).subscribe(({ raceId, sprint, response }) => {
      if (raceId !== this.raceSelected?.id || sprint !== this.isSprint) return;
      const rows = response.body ?? [];
      this.resultsVersion = response.headers.get('X-Results-Version') ?? '';
      this.reloadMessage.set('');
      // Keep editable selections and positions separate from objects held in the API cache.
      this.driversSelected = new Array(20).fill(null);
      this.retiredDrivers = [];
      this.positions.clear();
      this.isNewRace = rows.length === 0;
      for (const row of rows) {
        if (row.position) {
          const index = row.position.positionNumber - 1;
          this.driversSelected[index] = row.driver;
          this.positions.set(index, { ...row.position });
        } else {
          this.retiredDrivers.push(row.driver);
        }
      }
      if (sprint) {
        this.sprints.set(rows.map(row => new Sprint(
          this.raceSelected!, row.driver, row.position ? { ...row.position } : null,
        )));
      } else {
        const results = rows as Result[];
        this.results.set(results.map(row => new Result(
          this.raceSelected!, row.driver, row.position ? { ...row.position } : null, row.fastlap, row.pole,
        )));
        this.fastlapDriver.set(results.find(row => row.fastlap)?.driver);
        this.poleDriver.set(results.find(row => row.pole)?.driver);
      }
      this.loadedRaceId.set(raceId);
      this.baseline = this.snapshot();
      this.isLoading.set(false);
    });
    this.cacheService.screenDataOutdated$.pipe(
      switchMap(() => {
        const raceId = this.loadedRaceId();
        const sprint = this.isSprint;
        const version = this.resultsVersion;
        if (raceId === undefined || this.isLoading() || this.isSaving()) return EMPTY;
        return this.loadStoredRows(raceId, sprint).pipe(
          tap(response => {
            if (raceId === this.raceSelected?.id && sprint === this.isSprint && version === this.resultsVersion
                && response.headers.get('X-Results-Version') !== version) {
              this.reloadMessage.set('Otra sesión ha modificado los resultados. Recarga los datos de la carrera antes de guardar.');
            }
          }),
          catchError(() => EMPTY),
        );
      }),
      takeUntil(this.destroy$),
    ).subscribe();
  }

  private loadStoredRows(raceId: number, sprint: boolean): Observable<HttpResponse<(Result | Sprint)[]>> {
    return sprint ? this.sprintApiService.getAdminSprints(raceId) : this.resultApiService.getAdminResults(raceId);
  }

  reloadRace(): void {
    const race = this.raceSelected;
    if (!race) return;
    const confirmation = this.confirmDiscard();
    if (confirmation === true) this.loadRace(race);
    else if (confirmation !== false) void confirmation.then(discard => {
      if (discard) this.loadRace(race);
    });
  }
  
  ngOnInit(): void {
    this.checkIsSprint();
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
  }

  onRaceChange(newRace: Race): void {
    if (!newRace || (newRace.id === this.raceSelected?.id && this.selectedSprint === this.isSprint
        && this.loadedRaceId() !== undefined)) return;
    confirmSelectionChange(this.confirmDiscard(), this.raceSelector()?.racesForm.get('race'),
      this.raceSelected, newRace, () => this.loadRace(newRace));
  }

  hasUnsavedChanges(): boolean {
    return this.snapshot() !== this.baseline;
  }

  confirmDiscard(): boolean | Promise<boolean> {
    const dirty = this.hasUnsavedChanges();
    return this.unsavedChanges()?.confirm(dirty) ?? !dirty;
  }

  @HostListener('window:beforeunload', ['$event'])
  beforeUnload(event: BeforeUnloadEvent): void {
    if (this.hasUnsavedChanges()) {
      event.preventDefault();
      event.returnValue = '';
    }
  }

  private snapshot(): string {
    return JSON.stringify({
      positions: this.driversSelected.map(driver => driver?.id ?? null),
      retired: this.retiredDrivers.filter(driver => driver != null).map(driver => driver.id),
      fastlap: this.fastlapDriver()?.id ?? null,
      pole: this.poleDriver()?.id ?? null,
      date: this.raceDateToSave == null ? null : new Date(this.raceDateToSave).getTime(),
    });
  }

  private loadRace(newRace: Race): void {
    ++this.raceGeneration;
    this.selectedSprint = this.isSprint;
    this.resultsVersion = '';
    this.reloadMessage.set('');
    this.resetValuesRaceChange(newRace);
    this.results.set([]);
    this.sprints.set([]);
    this.loadedRaceId.set(undefined);
    this.isLoading.set(true);
    this.raceChanges$.next({ raceId: newRace.id, sprint: this.isSprint });
  }

  checkIsSprint(): void {
    this.isSprint = !!this.router.url.includes("sprint");
  }

  private resetValuesRaceChange(newRace: Race): void {
    if (this.raceSelected && this.raceSelected.id !== newRace.id) this.submitted.set(false);
    this.raceSelected = { ...newRace };
    this.pickerDate = new Date(newRace.dateStart);
    this.raceDateToSave = newRace.dateStart;
    this.fastlapDriver.set(undefined);
    this.poleDriver.set(undefined);
    this.driversSelected = new Array(20).fill(null);
    this.retiredDrivers = [];
    this.positions.clear();
    this.isNewRace = true;
    this.baseline = this.snapshot();
  }
 
  onDriverChangeFastLap(newDriver: Driver): void  {
    this.fastlapDriver.set(newDriver);
  }

  onDriverChangePole(newDriver: Driver): void {
    this.poleDriver.set(newDriver);
  }

  onDriverChangeResult(newDriver: Driver | null, position: number): void {
    this.changeDetector.markForCheck();
    if (position >= 0 && position < this.driversSelected.length) {
      this.driversSelected[position] = newDriver;
    }
  }

  addRetiredDriver(): void {
    this.retiredDrivers.push(null);
  }

  removeRetiredDriver(index: number): void {
    this.retiredDrivers.splice(index, 1);
  }

  saveResults(): void {
    if (!this.validateForm() || !this.canSave()) return;

    const dateStart = typeof this.raceDateToSave === 'string'
      ? this.raceDateToSave : serializeRaceDate(this.raceDateToSave!);
    const race: Race = { ...this.raceSelected!, dateStart };
    // The request uses this submission's snapshot even if another race is selected meanwhile.
    const rows = this.buildRowsToSave();
    const results = rows.map(({ driver, position }) => new Result(race, driver, position,
      this.fastlapDriver()?.id === driver.id ? 1 : 0,
      this.poleDriver()?.id === driver.id ? 1 : 0));
    const sprints = rows.map(({ driver, position }) => new Sprint(race, driver, position));
    const sprint = this.isSprint;
    const version = this.resultsVersion;
    const generation = this.raceGeneration;
    const submittedValues = this.snapshot();
    const save = sprint
      ? () => this.sprintApiService.saveSprints(sprints, version)
      : () => this.raceApiService.closeRace({ ...race, finished: 1 }, results, version);

    this.isSaving.set(true);
    defer(save).pipe(
      takeUntil(this.destroy$),
      tap(response => {
        if (!sprint) {
          this.raceSelector()?.races.update(races => races.map(option =>
            option.id === race.id ? { ...option, dateStart } : option));
          if (race.id === this.raceSelected?.id) {
            this.raceSelected = { ...this.raceSelected, dateStart };
          }
        }
        if (generation === this.raceGeneration && race.id === this.raceSelected?.id
            && sprint === this.isSprint && version === this.resultsVersion) {
          this.baseline = submittedValues;
          this.resultsVersion = response.headers.get('X-Results-Version') ?? '';
          this.reloadMessage.set('');
        }
        this.messageInfoService.showSuccess(response.body ?? '');
      }),
      catchError(error => {
        if (error.status === 409 && race.id === this.raceSelected?.id && sprint === this.isSprint) {
          this.reloadMessage.set(typeof error.error === 'string' ? error.error : 'Recarga los datos de la carrera antes de guardar.');
        }
        this.messageInfoService.showError(error, error);
        console.error(error);
        return EMPTY;
      }),
      finalize(() => this.isSaving.set(false)),
    ).subscribe();
  }

  get gridError(): string {
    if (!this.submitted() || !this.fieldsValid()) return '';
    return this.validateDrivers().message;
  }

  private fieldsValid(): boolean {
    return !!this.raceSelected && !!this.raceDate
      && (this.isSprint || !!this.fastlapDriver() && !!this.poleDriver());
  }

  private validateForm(): boolean {
    this.submitted.set(true);
    return this.fieldsValid() && this.validateDrivers().valid;
  }

  private validateDrivers(): { valid: boolean; message: string } {
    const drivers = [...this.driversSelected, ...this.retiredDrivers];
    if (!drivers.some(driver => driver)) {
      return {
        valid: false,
        message: 'Debes seleccionar al menos un piloto'
      };
    }

    const selectedIds = new Set<number>();
    for (const driver of drivers) {
      if (driver) {
        if (selectedIds.has(driver.id)) {
          return {
            valid: false,
            message: `El piloto ${driver.name} está duplicado`
          };
        }
        selectedIds.add(driver.id);
      }
    }

    if (!this.isSprint) {
      for (const [driver, flag] of [[this.poleDriver(), 'pole'], [this.fastlapDriver(), 'vuelta rápida']] as const) {
        if (driver && !selectedIds.has(driver.id)) {
          return { valid: false,
            message: `El piloto con la ${flag} debe estar en la parrilla o en la lista de pilotos que no terminaron` };
        }
      }
    }

    return { valid: true, message: '' };
  }

  private buildRowsToSave(): { driver: Driver; position: Position | null }[] {
    const rows: { driver: Driver; position: Position | null }[] = [];
    this.driversSelected.forEach((driver, index) => {
      if (!driver) return;
      // New grids compact gaps; loaded grids keep their original position ids and numbers.
      const number = this.isNewRace ? rows.length + 1 : index + 1;
      const position = this.positions.get(index) ?? new Position(number, number, 0);
      rows.push({ driver, position: { ...position } });
    });
    for (const driver of this.retiredDrivers) {
      if (driver) rows.push({ driver, position: null });
    }
    return rows;
  }

  deleteResults(): void {
    const raceId = this.raceSelected!.id;
    const sprint = this.isSprint;
    if (this.isSprint) {
      this.sprintApiService.deleteSprintsFromRace(raceId).pipe(
        takeUntil(this.destroy$),
        catchError((error) => {
          this.messageInfoService.showError(error, error);
          console.error(error);
          return EMPTY;
        })
      ).subscribe((success: string) => {
        this.messageInfoService.showSuccess(success);
        this.visible.set(false);
        if (raceId === this.raceSelected?.id && sprint === this.isSprint) this.loadRace(this.raceSelected);
      });
    } else {
      this.resultApiService.deleteResultsFromRace(raceId).pipe(
        takeUntil(this.destroy$),
        catchError((error) => {
          this.messageInfoService.showError(error, error);
          console.error(error);
          return EMPTY;
        })
      ).subscribe((success: string) => {
        this.messageInfoService.showSuccess(success);
        this.visible.set(false);
        if (raceId === this.raceSelected?.id && sprint === this.isSprint) this.loadRace(this.raceSelected);
      });
    }
  }
}
