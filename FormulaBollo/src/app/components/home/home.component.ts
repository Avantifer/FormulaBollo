import { ImageVariantsDirective } from '../../../shared/directives/image-variants.directive';
import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { HomeDriversComponent } from "./home-drivers/home-drivers.component";
import { HomeTeamsComponent } from "./home-teams/home-teams.component";
import { IMAGE_LOADER, NgOptimizedImage } from '@angular/common';
import { ImageService } from '../../../shared/services/image.service';
import { HomeConfigurationComponent } from "./home-configuration/home-configuration.component";
import { environment } from '../../../environments/environment';

@Component({
  changeDetection: ChangeDetectionStrategy.OnPush,
  selector: 'app-home',
  providers: [{ provide: IMAGE_LOADER, useFactory: () => inject(ImageService).variantLoader }],
  imports: [
    ImageVariantsDirective,
    NgOptimizedImage,
    HomeDriversComponent,
    HomeTeamsComponent,
    HomeConfigurationComponent
  ],
  templateUrl: './home.component.html',
  styleUrl: './home.component.scss'
})
export class HomeComponent {
  protected readonly seasonNumber = environment.seasonActual.number;
  protected readonly imageService: ImageService = inject(ImageService);
  protected readonly heroImageFailed = signal(false);

}
