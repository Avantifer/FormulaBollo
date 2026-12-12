import { ImageVariantsDirective } from '../../../../../shared/directives/image-variants.directive';
import { isVacantDriver } from '../../../drivers/drivers-ranking/drivers-ranking.component';
import { UtilsService } from './../../../../../shared/services/utils.service';
import { ChangeDetectionStrategy, Component, effect, inject, input, InputSignal } from '@angular/core';
import { DriverPoints } from '../../../../../shared/models/driverPoints';
import { Driver } from '../../../../../shared/models/driver';
import { RouterLink } from '@angular/router';
import { SpaceToUnderscorePipe } from '../../../../../shared/pipes/spaceToUnderscore.pipe';
import { ImageService } from '../../../../../shared/services/image.service';

@Component({
  changeDetection: ChangeDetectionStrategy.OnPush,
  selector: 'app-top3-drivers',
  imports: [
    ImageVariantsDirective,
    RouterLink,
    SpaceToUnderscorePipe
  ],
  templateUrl: './top3-drivers.component.html'
})
export class Top3DriversComponent {
  protected readonly utilsService: UtilsService = inject(UtilsService);
  protected readonly imageService: ImageService = inject(ImageService);
  
  readonly top3: InputSignal<Driver[] | DriverPoints[]> = input<Driver[] | DriverPoints[]>([]);  
  protected displayTop3: DriverPoints[] = [];
  protected pointGaps: number[] = [];

  constructor() {
    effect(() => {
      this.prepareDisplayDrivers();
    });
  }

  private prepareDisplayDrivers(): void {
    const drivers = (this.top3() as Array<Driver | DriverPoints | undefined>).filter((d): d is Driver | DriverPoints => !!d);
    const leaderPoints = (drivers[0] as DriverPoints | undefined)?.totalPoints;
    this.pointGaps = drivers.map(driver => {
      const points = (driver as DriverPoints).totalPoints;
      return leaderPoints !== undefined && points !== undefined ? leaderPoints - points : 0;
    });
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
  }
}
