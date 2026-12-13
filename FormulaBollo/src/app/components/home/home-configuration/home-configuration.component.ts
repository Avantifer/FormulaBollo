import { CacheService } from '../../../../shared/services/cache.service';
import { ChangeDetectionStrategy, Component, inject, signal, Signal } from '@angular/core';
import { ConfigurationApiService } from '../../../../shared/services/api/configuration-api.service';
import { Configuration } from '../../../../shared/models/configuration';
import { catchError, tap } from 'rxjs';
import { environment } from '../../../../environments/environment';
import { ERROR_CONFIGURATION_FETCH } from '../../../constants';
import { SkeletonModule } from 'primeng/skeleton';

import { toSignal } from '@angular/core/rxjs-interop';
import { UtilsService } from '../../../../shared/services/utils.service';


@Component({
  changeDetection: ChangeDetectionStrategy.OnPush,
  selector: 'app-home-configuration',
  imports: [
    SkeletonModule
],
  templateUrl: './home-configuration.component.html'
})
export class HomeConfigurationComponent {
  private readonly cache = inject(CacheService);
  private readonly configurationApiService: ConfigurationApiService = inject(ConfigurationApiService);
  private readonly utilsService: UtilsService = inject(UtilsService);
  protected readonly loading = signal(true);
  protected readonly skeletonConfigurations: Configuration[] = [
    'Carrera', 'Clasificación', 'Rendimiento del vehículo', 'Configuración del coche',
    'Categoría del vehículo', 'Reglas y banderas', 'Fantasma', 'Daños monoplaza',
    'Frecuencia de los daños', 'Vuelta de formación', 'Tipo de superficie', 'Colisiones',
    'Coche de seguridad', 'Combustible bajo', 'Normativa del parc fermé',
    'Severidad al saltarse curvas', 'Temperatura neumáticos'
  ].map((setting, id) => ({ id, setting, settingValue: '' }));

  protected configurations: Signal<Configuration[]> = toSignal(
    this.cache.refreshOnPublish(() => this.configurationApiService.getAllConfigurations(environment.seasonActual.number))
    .pipe(
      catchError((error) => this.utilsService.handleError(ERROR_CONFIGURATION_FETCH, error, [])),
      tap(() => this.loading.set(false))
    ),
    { initialValue: [] }
  );
}
