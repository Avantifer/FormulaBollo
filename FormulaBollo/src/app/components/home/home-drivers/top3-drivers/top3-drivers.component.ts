import { ImageVariantsDirective } from '../../../../../shared/directives/image-variants.directive';
import { isVacantDriver } from '../../../drivers/drivers-ranking/drivers-ranking.component';
import { UtilsService } from './../../../../../shared/services/utils.service';
import { ChangeDetectionStrategy, Component, effect, inject, input, InputSignal } from '@angular/core';
import { DriverPoints } from '../../../../../shared/models/driverPoints';
import { Driver } from '../../../../../shared/models/driver';
import { RouterLink } from '@angular/router';
import { SpaceToUnderscorePipe } from '../../../../../shared/pipes/spaceToUnderscore.pipe';
import { ImageService } from '../../../../../shared/services/image.service';
import { Top10DriversComponent } from '../top10-drivers/top10-drivers.component';

@Component({
  changeDetection: ChangeDetectionStrategy.OnPush,
  selector: 'app-top3-drivers',
  host: { class: 'block' },
  imports: [
    ImageVariantsDirective,
    RouterLink,
    SpaceToUnderscorePipe,
    Top10DriversComponent
  ],
  templateUrl: './top3-drivers.component.html'
})
export class Top3DriversComponent {
  protected readonly utilsService: UtilsService = inject(UtilsService);
  protected readonly imageService: ImageService = inject(ImageService);
  
  readonly top3: InputSignal<Driver[] | DriverPoints[]> = input<Driver[] | DriverPoints[]>([]);  
  protected displayTop3: DriverPoints[] = [];
  protected podiumDrivers: DriverPoints[] = [];

  constructor() {
    effect(() => {
      this.prepareDisplayDrivers();
    });
  }

  private prepareDisplayDrivers(): void {
    const drivers = (this.top3() as Array<Driver | DriverPoints | undefined>).filter((d): d is Driver | DriverPoints => !!d);
    this.displayTop3 = drivers.map((driver: Driver | DriverPoints, index: number) => {
      if ((driver as DriverPoints).totalPoints !== undefined) {
        return driver as DriverPoints;
      }

      return {
        driver: driver as Driver,
        rank: isVacantDriver(driver as Driver) ? 0 : index + 1,
        totalPoints: 0,
        positionChange: "SAME",
        positionChangeAmount: 0
      };
    });
    this.podiumDrivers = [...this.displayTop3];
    if (this.podiumDrivers.length > 1) {
      [this.podiumDrivers[0], this.podiumDrivers[1]] = [this.podiumDrivers[1], this.podiumDrivers[0]];
    }
  }
}
