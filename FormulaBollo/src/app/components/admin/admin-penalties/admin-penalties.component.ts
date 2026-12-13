import { ChangeDetectionStrategy, ChangeDetectorRef, Component, computed, HostListener, inject, OnDestroy, signal, viewChild, WritableSignal } from '@angular/core';
import { UnsavedChangesDialogComponent } from '../../../../shared/components/unsaved-changes-dialog/unsaved-changes-dialog.component';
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
import { AbstractControl, FormsModule } from '@angular/forms';
import { Penalty } from '../../../../shared/models/penalty';
import { PenaltiesApiService } from '../../../../shared/services/api/penalties-api.service';
import { catchError, defer, EMPTY, finalize, map, startWith, Subject, switchMap, takeUntil } from 'rxjs';
import { MessageInfoService } from '../../../../shared/services/toastInfo.service';
import { ERROR_PENALTIES_FETCH } from '../../../constants';
import { SpaceToUnderscorePipe } from '../../../../shared/pipes/spaceToUnderscore.pipe';
import { TableModule } from 'primeng/table';
import { confirmSelectionChange } from '../../../../shared/helpers/confirm-selection-change';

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
    UnsavedChangesDialogComponent,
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
  private readonly raceSelector = viewChild(SelectRacesComponent);
  private readonly driverSelector = viewChild(SelectDriversComponent);
  private readonly severitySelector = viewChild(SelectPenaltySeveritiesComponent);
  private readonly unsavedChanges = viewChild(UnsavedChangesDialogComponent);
  private baselineText = '';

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
  readonly penaltiesTable = signal<Penalty[]>([]);
  readonly tableLoading = signal(true);
  readonly tableLoadFailed = signal(false);
  private readonly tableReload$ = new Subject<void>();

  private readonly destroy$: Subject<void> = new Subject<void>();
  private destroyed = false;
  private readonly selectionChanges$ = new Subject<PenaltySelection | undefined>();

  constructor() {
    this.tableReload$.pipe(
      startWith(undefined),
      switchMap(() => {
        this.tableLoading.set(true);
        this.tableLoadFailed.set(false);
        return this.penaltyApiService.getPenaltiesPerDriver().pipe(
          catchError(error => {
            this.tableLoading.set(false);
            this.tableLoadFailed.set(true);
            this.messageInfoService.showError(ERROR_PENALTIES_FETCH, error);
            console.error(error);
            return EMPTY;
          }),
        );
      }),
      takeUntil(this.destroy$),
    ).subscribe(penalties => {
      this.penaltiesTable.set(penalties);
      this.tableLoading.set(false);
    });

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
      this.baselineText = this.penaltiesToShow();
      this.loadedPenaltyCount.set(penalties.length);
      this.loadedSelection.set(selection);
      this.isLoading.set(false);
    });
  }

  ngOnDestroy(): void {
    this.destroyed = true;
    this.destroy$.next();
    this.destroy$.complete();
    this.selectionChanges$.complete();
    this.tableReload$.complete();
  }

  reloadPenaltiesTable(): void {
    this.tableReload$.next();
  }

  onPenaltySeverityChange(newPenaltySeverity: PenaltySeverity): void {
    this.changeSelection(this.penaltySeveritySelected, newPenaltySeverity,
      this.severitySelector()?.penaltySeveritiesForm.get('penaltySeverity'),
      value => { this.penaltySeveritySelected = value; });
  }

  onDriverChange(newDriver: Driver): void {
    this.changeSelection(this.driverSelected, newDriver, this.driverSelector()?.driversForm.get('driver'),
      value => { this.driverSelected = value; });
  }

  onRaceChange(newRace: Race): void {
    this.changeSelection(this.raceSelected, newRace, this.raceSelector()?.racesForm.get('race'),
      value => { this.raceSelected = value; });
  }

  private changeSelection<T extends { id: number }>(previous: T | undefined, next: T | null | undefined,
    control: AbstractControl | null | undefined, select: (value: T | undefined) => void): void {
    this.changeDetector.markForCheck();
    if (previous?.id === next?.id) return;
    confirmSelectionChange(this.confirmDiscard(), control, previous, next, () => {
      select(next ?? undefined);
      this.loadPenalties();
    });
  }

  hasUnsavedChanges(): boolean {
    return this.penaltiesToShow() !== this.baselineText;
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
  
  cleanPenalties(): void {
    const cleanPenalties: string[] = this.penaltiesToShow()
      .split(/\r?\n/)
      .map(item => item.trim())
      .filter(item => item !== "");
    
    this.penaltiesToSave = [];

    cleanPenalties.forEach((reason: string) => {
      const penalty: Penalty = new Penalty(0, this.raceSelected!, this.driverSelected!, reason, this.penaltySeveritySelected!, this.raceSelected?.season ?? this.actualSeason);
      this.penaltiesToSave.push(penalty);
    });
  }

  private isValidForm(): boolean {
    this.submitted.set(true);
    return !!this.raceSelected && !!this.driverSelected && !!this.penaltySeveritySelected;
  }

  getPenaltiesPerDriverAndPerRace(): void {
    const confirmation = this.confirmDiscard();
    if (confirmation === true) this.loadPenalties();
    else if (confirmation !== false) void confirmation.then(discard => {
      if (discard) this.loadPenalties();
    });
  }

  private loadPenalties(): void {
    this.penaltiesToShow.set('');
    this.baselineText = '';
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
    const submittedText = this.penaltiesToShow();
    let saved = false;
    this.isSaving.set(true);
    defer(() => this.penaltyApiService.savePenalties(
      this.penaltiesToSave, this.driverSelected!.id, this.raceSelected!.id, this.penaltySeveritySelected!.id,
    )).pipe(
      catchError((error) => {
        this.messageInfoService.showError(error, error);
        console.error(error);
        return EMPTY;
      }),
      finalize(() => {
        if (this.destroyed) return;
        this.isSaving.set(false);
        if (saved) this.reloadPenaltiesTable();
      }),
    ).subscribe((success: string) => {
      saved = true;
      this.messageInfoService.showSuccess(success);
      if (this.destroyed) return;
      if (this.loadedSelection() === selection) {
        this.baselineText = submittedText;
        this.loadedPenaltyCount.set(savedCount);
        this.deleteConfirmationVisible.set(false);
      }
    });
  }
}
