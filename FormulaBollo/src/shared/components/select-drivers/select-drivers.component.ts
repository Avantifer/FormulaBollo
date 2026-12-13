import { CommonModule } from '@angular/common';
import { ChangeDetectionStrategy, Component, effect, EventEmitter, inject, Input, input, InputSignal, Output, signal, WritableSignal, OnInit } from '@angular/core';
import { DriverApiService } from '../../services/api/driver-api.service';
import { MessageInfoService } from '../../services/toastInfo.service';
import { Driver } from '../../models/driver';
import { FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';
import { SelectModule } from 'primeng/select';
import { Season } from '../../models/season';
import { environment } from '../../../environments/environment';
import { ERROR_DRIVER_FETCH } from '../../../app/constants';
import { SpaceToUnderscorePipe } from '../../pipes/spaceToUnderscore.pipe';

@Component({
  changeDetection: ChangeDetectionStrategy.OnPush,
  selector: 'select-drivers',
  imports: [
    CommonModule,
    ReactiveFormsModule,
    SelectModule,
    SpaceToUnderscorePipe
  ],
  templateUrl: './select-drivers.component.html'
})
export class SelectDriversComponent implements OnInit {
  @Input() invalid = false;
  @Input() describedBy: string | undefined;

  private readonly driverApiService: DriverApiService = inject(DriverApiService);
  private readonly messageInfoService: MessageInfoService = inject(MessageInfoService);

  @Output() driverChanged = new EventEmitter<Driver>();
  readonly loading = signal(true);
  @Input() position?: number;
  @Input() ariaLabel = 'Piloto';
  private _driverId?: number;

  @Input()
  set driverId(value: number | undefined) {
    this._driverId = value;

    if (this.drivers().length) {
      const selected = this.drivers().find(driver => driver.id === value);
      this.driversForm.get('driver')?.setValue(selected ?? null, { emitEvent: false });
    }
  }

  get driverId(): number | undefined {
    return this._driverId;
  }

  readonly season: InputSignal<Season> = input(environment.seasonActual);
  private previousSeasonSelected?: Season;
  public readonly drivers: WritableSignal<Driver[]> = signal<Driver[]>([]);
  public driversForm: FormGroup = new FormGroup({
    driver: new FormControl()
  });


  protected readonly selectedDriver = signal<Driver | null>(null);
  constructor() {
    // Model writes with emitEvent: false still update the selection rendered by OnPush.
    (this.driversForm.get('driver') as FormControl<Driver | null>)
      .registerOnChange((value: Driver | null) => this.selectedDriver.set(value));

    effect(() => {
      const currentSeason = this.season();

      if (currentSeason && currentSeason !== this.previousSeasonSelected) {
        this.obtainAllDrivers();
      }

      this.previousSeasonSelected = currentSeason;
    });
  }

  ngOnInit(): void {
    this.changeDriverListener();
  }

  changeDriverListener(): void {
    this.driversForm.get('driver')?.valueChanges
      .subscribe((newDriver) => {
        this.selectedDriver.set(newDriver);
        this.driverChanged.emit(newDriver);
      });
  }

  obtainAllDrivers(): void {
    this.loading.set(true);
    this.driverApiService
    .getAllDrivers(this.season().number)
    .subscribe({
      next: (drivers: Driver[]) => {
          this.loading.set(false);
          this.drivers.set(drivers);
          
          if (this.position != undefined) {
            this.driversForm.get('driver')?.setValue(drivers[this.position]);
          } else if (this.driverId != undefined) {
            this.driversForm.get('driver')?.setValue(drivers.filter((driver: Driver) => driver.id === this.driverId)[0]);
          } else {
            this.driversForm.get('driver')?.reset();
          }

        },
        error: (error) => {
          this.loading.set(false);
          this.messageInfoService.showError(ERROR_DRIVER_FETCH, error);
          console.error(error);
        }
      }); 
  }
}
