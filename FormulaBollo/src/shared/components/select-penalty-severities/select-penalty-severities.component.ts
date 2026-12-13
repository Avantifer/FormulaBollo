import { ChangeDetectionStrategy, Component, EventEmitter, inject, Input, Output, signal, WritableSignal, OnInit } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';
import { SelectModule } from 'primeng/select';
import { PenaltySeverityApiService } from '../../services/api/penalty-severity-api.service';
import { MessageInfoService } from '../../services/toastInfo.service';
import { PenaltySeverity } from '../../models/penaltySeverity';
import { ERROR_PENALTIES_FETCH } from '../../../app/constants';

@Component({
  changeDetection: ChangeDetectionStrategy.OnPush,
  selector: 'select-penalty-severities',
  imports: [ReactiveFormsModule, SelectModule],
  templateUrl: './select-penalty-severities.component.html'
})
export class SelectPenaltySeveritiesComponent implements OnInit {
  @Input() invalid = false;
  @Input() describedBy: string | undefined;
  @Input() ariaLabel: string | undefined;

  private readonly penaltySeverityApiService: PenaltySeverityApiService = inject(PenaltySeverityApiService);
  private readonly messageInfoService: MessageInfoService = inject(MessageInfoService);
  @Output() penaltySeverityChanged = new EventEmitter<PenaltySeverity>();
  readonly loading = signal(true);
  
  public readonly penaltySeverities: WritableSignal<PenaltySeverity[]> = signal<PenaltySeverity[]>([]);
  public penaltySeveritiesForm: FormGroup = new FormGroup({
    penaltySeverity: new FormControl<PenaltySeverity | null>(null)
  });

  protected readonly selectedSeverity = signal<PenaltySeverity | null>(null);

  constructor() {
    // Model writes with emitEvent: false still update the selection rendered by OnPush.
    (this.penaltySeveritiesForm.get('penaltySeverity') as FormControl<PenaltySeverity | null>)
      .registerOnChange((value: PenaltySeverity | null) => this.selectedSeverity.set(value));
  }

  ngOnInit(): void {
    this.obtainAllPenaltySeverities();
    this.changePenaltySeverityListener();
  }

  changePenaltySeverityListener(): void {
    this.penaltySeveritiesForm.get('penaltySeverity')?.valueChanges
      .subscribe((newPenaltySeverity) => {
        this.selectedSeverity.set(newPenaltySeverity);
        this.penaltySeverityChanged.emit(newPenaltySeverity);
      });
  }

  obtainAllPenaltySeverities(): void {
    this.loading.set(true);
    this.penaltySeverityApiService.getAllPenaltiesSeverity()
      .subscribe({
        next: (penaltySeverities) => {
          this.loading.set(false);
          this.penaltySeverities.set(penaltySeverities);
          if (this.penaltySeverities().length > 0) {
            setTimeout(() => {
              this.penaltySeveritiesForm.get('penaltySeverity')?.setValue(this.penaltySeverities()[0]);
            });
          }
        },
        error: (error) => {
          this.loading.set(false);
          this.messageInfoService.showError(ERROR_PENALTIES_FETCH, error);
          console.error(error);
        }
      });
  }
}
