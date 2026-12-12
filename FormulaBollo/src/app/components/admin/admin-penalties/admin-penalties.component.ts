import { ChangeDetectionStrategy, ChangeDetectorRef, Component, computed, inject, OnDestroy, Signal, signal, WritableSignal } from '@angular/core';
import { SelectDriversComponent } from '../../../../shared/components/select-drivers/select-drivers.component';
import { SelectRacesComponent } from '../../../../shared/components/select-races/select-races.component';
import { SelectPenaltySeveritiesComponent } from '../../../../shared/components/select-penalty-severities/select-penalty-severities.component';
import { Season } from '../../../../shared/models/season';
import { environment } from '../../../../environments/environment';
import { PenaltySeverity } from '../../../../shared/models/penaltySeverity';
import { Driver } from '../../../../shared/models/driver';
import { Race } from '../../../../shared/models/race';
import { TextareaModule } from 'primeng/textarea';
import { ButtonModule } from 'primeng/button';
import { DialogModule } from 'primeng/dialog';
import { DividerModule } from 'primeng/divider';
import { CardModule } from 'primeng/card';
import { FormsModule } from '@angular/forms';
import { Penalty } from '../../../../shared/models/penalty';
import { PenaltiesApiService } from '../../../../shared/services/api/penalties-api.service';
import { catchError, defer, EMPTY, finalize, map, Subject, switchMap, takeUntil } from 'rxjs';
import { MessageInfoService } from '../../../../shared/services/toastInfo.service';
import { toSignal } from '@angular/core/rxjs-interop';
import { UtilsService } from '../../../../shared/services/utils.service';
import { ERROR_PENALTIES_FETCH } from '../../../constants';
import { SpaceToUnderscorePipe } from '../../../../shared/pipes/spaceToUnderscore.pipe';
import { TableModule } from 'primeng/table';

type PenaltySelection = { driverId: number; raceId: number; severityId: number };

@Component({
  selector: 'app-admin-penalties',
  imports: [
    ButtonModule,
    TextareaModule,
    DialogModule,
    DividerModule,
    TableModule,
    CardModule,
    FormsModule,
    SelectDriversComponent,
    SelectRacesComponent,
    SelectPenaltySeveritiesComponent,
    SpaceToUnderscorePipe
  ],
  templateUrl: './admin-penalties.component.html',
  styleUrl: './admin-penalties.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class AdminPenaltiesComponent implements OnDestroy {
  private readonly changeDetector = inject(ChangeDetectorRef);
  private readonly penaltyApiService: PenaltiesApiService = inject(PenaltiesApiService);
  private readonly messageInfoService: MessageInfoService = inject(MessageInfoService);
  private readonly utilsService: UtilsService = inject(UtilsService);

  readonly submitted = signal(false);
  readonly isLoading = signal(false);
  readonly isSaving = signal(false);
  readonly loadFailed = signal(false);
  readonly loadedPenaltyCount = signal(0);
  readonly deleteConfirmationVisible = signal(false);
  private readonly loadedSelection = signal<PenaltySelection | undefined>(undefined);
  readonly canSave = computed(() => {
    const loaded = this.loadedSelection();
    return loaded !== undefined && loaded.raceId === this.raceSelected?.id
      && loaded.driverId === this.driverSelected?.id && loaded.severityId === this.penaltySeveritySelected?.id
      && !this.isLoading() && !this.isSaving();
  });
  readonly actualSeason: Season = environment.seasonActual;
  penaltySeveritySelected: PenaltySeverity | undefined;
  driverSelected: Driver | undefined;
  raceSelected: Race | undefined;
  visible: boolean = false;
  readonly penaltiesToShow: WritableSignal<string> = signal("");
  penaltiesToSave: Penalty[] = [];
  penaltiesTable: Signal<Penalty[]> = toSignal(
    this.penaltyApiService.getPenaltiesPerDriver()
    .pipe(
      catchError((error) => this.utilsService.handleError(ERROR_PENALTIES_FETCH, error, []))
    ),
    { initialValue: [] }
  );

  private readonly destroy$: Subject<void> = new Subject<void>();
  private readonly selectionChanges$ = new Subject<PenaltySelection | undefined>();

  constructor() {
    this.selectionChanges$.pipe(
      switchMap(selection => {
        if (!selection) return EMPTY;
        return this.penaltyApiService.getPenaltiesPerDriverAndPerRace(
          selection.driverId, selection.raceId, selection.severityId,
        ).pipe(
          map(penalties => ({ selection, penalties })),
          catchError(error => {
            this.isLoading.set(false);
            this.loadFailed.set(true);
            this.messageInfoService.showError(error, error);
            console.error(error);
            return EMPTY;
          }),
        );
      }),
      takeUntil(this.destroy$),
    ).subscribe(({ selection, penalties }) => {
      this.penaltiesToShow.set(penalties.map(penalty => penalty.reason).join('\n'));
      this.loadedPenaltyCount.set(penalties.length);
      this.loadedSelection.set(selection);
      this.isLoading.set(false);
    });
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
    this.selectionChanges$.complete();
  }

  onPenaltySeverityChange(newPenaltySeverity: PenaltySeverity): void {
    this.changeDetector.markForCheck();
    this.penaltySeveritySelected = newPenaltySeverity;
    this.getPenaltiesPerDriverAndPerRace();
  }

  onDriverChange(newDriver: Driver): void {
    this.changeDetector.markForCheck();
    this.driverSelected = newDriver;
    this.getPenaltiesPerDriverAndPerRace();
  }

  onRaceChange(newRace: Race): void {
    this.changeDetector.markForCheck();
    this.raceSelected = newRace;
    this.getPenaltiesPerDriverAndPerRace();
  }
  
  cleanPenalties(): void {
    const cleanPenalties: string[] = this.penaltiesToShow()
      .split(/\r?\n/)
      .map(item => item.trim())
      .filter(item => item !== "");
    
    this.penaltiesToSave = [];

    cleanPenalties.forEach((reason: string) => {
      const penalty: Penalty = new Penalty(0, this.raceSelected!, this.driverSelected!, reason, this.penaltySeveritySelected!, this.actualSeason);
      this.penaltiesToSave.push(penalty);
    });
  }

  private isValidForm(): boolean {
    this.submitted.set(true);
    return !!this.raceSelected && !!this.driverSelected && !!this.penaltySeveritySelected;
  }

  getPenaltiesPerDriverAndPerRace(): void {
    this.penaltiesToShow.set('');
    this.loadedPenaltyCount.set(0);
    this.deleteConfirmationVisible.set(false);
    this.loadedSelection.set(undefined);
    this.loadFailed.set(false);
    const selection = this.driverSelected && this.raceSelected && this.penaltySeveritySelected
      ? { driverId: this.driverSelected.id, raceId: this.raceSelected.id, severityId: this.penaltySeveritySelected.id }
      : undefined;
    this.isLoading.set(!!selection);
    this.selectionChanges$.next(selection);
  }

  savePenalties(): void {
    if (!this.isValidForm() || !this.canSave()) return;

    this.cleanPenalties();
    if (this.penaltiesToSave.length === 0 && this.loadedPenaltyCount() > 0) {
      this.deleteConfirmationVisible.set(true);
      return;
    }
    this.persistPenalties();
  }

  confirmDeletePenalties(): void {
    if (!this.deleteConfirmationVisible() || !this.canSave()) return;
    this.cleanPenalties();
    this.persistPenalties();
  }

  private persistPenalties(): void {
    const selection = this.loadedSelection();
    const savedCount = this.penaltiesToSave.length;
    this.isSaving.set(true);
    defer(() => this.penaltyApiService.savePenalties(
      this.penaltiesToSave, this.driverSelected!.id, this.raceSelected!.id, this.penaltySeveritySelected!.id,
    )).pipe(
      takeUntil(this.destroy$),
      catchError((error) => {
        this.messageInfoService.showError(error, error);
        console.error(error);
        return EMPTY;
      }),
      finalize(() => this.isSaving.set(false)),
    ).subscribe((success: string) => {
      if (this.loadedSelection() === selection) {
        this.loadedPenaltyCount.set(savedCount);
        this.deleteConfirmationVisible.set(false);
      }
      this.messageInfoService.showSuccess(success);
    });
  }
}
