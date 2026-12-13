import { CacheService } from '../../../../shared/services/cache.service';
import { ChangeDetectionStrategy, Component, computed, DestroyRef, inject, input, OnChanges, signal } from '@angular/core';
import { Subscription } from 'rxjs';
import { ChartModule } from 'primeng/chart';
import { SkeletonModule } from 'primeng/skeleton';
import ChartDataLabels from 'chartjs-plugin-datalabels';
import { Season } from '../../../../shared/models/season';
import { StatisticsOverview } from '../../../../shared/models/statistics';
import { StatisticsApiService } from '../../../../shared/services/api/statistics-api.service';
import { ThemeService } from '../../../../shared/services/theme.service';
import { teamMarkColors } from '../../../constants';
import { buildStatisticsCharts, centerTextPlugin, isVacant, StatisticsPalette } from './general-stats.charts';

@Component({
  selector: 'app-general-stats',
  imports: [ChartModule, SkeletonModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './general-stats.component.html',
  styleUrl: './general-stats.component.scss'
})
export class GeneralStatsComponent implements OnChanges {
  private readonly cache = inject(CacheService);
  private readonly api = inject(StatisticsApiService);
  private readonly theme = inject(ThemeService);
  private readonly destroyRef = inject(DestroyRef);
  readonly seasonSelected = input(new Season(0, 'Total', 0));
  readonly typeSelected = input('Pilotos');
  protected readonly overview = signal<StatisticsOverview | null>(null);
  protected readonly loading = signal(true);
  protected readonly loadError = signal(false);
  protected readonly plugins = [ChartDataLabels, centerTextPlugin];
  private readonly media = window.matchMedia('(max-width: 639px)');
  protected readonly mobile = signal(this.media.matches);
  private readonly disclosureMedia = window.matchMedia('(max-width: 767px)');
  protected readonly narrow = signal(this.disclosureMedia.matches);
  private readonly cardStates = signal<ReadonlyMap<string, boolean>>(new Map());
  protected readonly remainingPointsOpen = signal(false);
  private request?: Subscription;
  private loadedSeason?: number;
  protected readonly skeletons = computed(() => {
    const mobile = this.mobile();
    const n = mobile ? 5 : 8;
    const bar = Math.max(240, n * 38 + 45);
    const grouped = Math.max(260, n * 48 + 60);
    const rows: [string, string, string, number, number, number, string][] = this.isTeams() ? [
      ['evolution', 'El pulso de los equipos', 'Puntos de carrera acumulados; ' + (mobile ? 'los cinco líderes.' : 'todos los equipos.'), 8, 350, mobile ? 5 : 10, 'Incluye puntos de sprint. Cada trazo se identifica por el nombre de su etiqueta final y por su muestra de color y trazo.'],
      ['share', 'Cuota de puntos', 'Porcentaje de puntos totales de la liga que aporta cada equipo.', 4, 220, 6, 'Los cinco primeros y el resto. Los colores de las marcas identifican al equipo actual.'],
      ['points', 'Puntos del constructor', 'Puntuación oficial del equipo, incluidos los puntos de sprint.', 6, 425, 0, 'Todos los equipos; los equipos sin puntos se conservan al final.'],
      ['contributions', 'Quién firma los puntos', 'Puntos personales de los dos pilotos de la pareja actual.', 6, mobile ? 300 : 540, 0, 'Los totales personales pueden diferir del constructor por cambios de equipo o de alineación.'],
      ['wins-podiums', 'Victorias y presencia en el podio', 'Cada punto es un equipo; el eje vertical cuenta todos sus podios.', 6, 300, 5, ''],
      ['winners', 'Reparto de victorias', 'Cuota de victorias de cada equipo sobre el total de la liga.', 6, 220, 6, 'Los cinco primeros y el resto. Los colores de las marcas identifican al equipo actual.'],
      ['one-lap', 'Poles y vueltas rápidas', 'Comparación de los equipos con mayor puntuación total.', 6, mobile ? 300 : 540, 0, ''],
      ['duels', 'Duelo de compañeros', 'Carreras en las que cada piloto quedó por delante de su pareja.', 6, mobile ? 240 : 425, 0, 'Solo parejas identificadas; se excluyen vacantes. A la izquierda el piloto A, a la derecha el B.'],
      ['finished', 'Carreras terminadas', 'Suma de llegadas a meta de los pilotos de cada equipo.', 6, 425, 0, 'Una carrera con dos coches en meta cuenta como dos llegadas.'],
      ['double', 'Sumar con los dos coches', 'Carreras con doble puntuación frente a carreras con doble podio.', 6, mobile ? 300 : 540, 0, ''],
      ['reliability', 'Fiabilidad del equipo', 'Carreras con posición final frente a carreras sin ella; porcentaje de participaciones.', 6, mobile ? 300 : 540, 0, 'Cada piloto cuenta como una participación. Sin terminar incluye abandonos y carreras sin participar: no se distinguen en los datos.'],
      ['penalties', 'Penalizaciones', 'Número de sanciones asignadas a cada constructor.', 6, mobile ? 240 : 425, 0, ''],
      ['average', 'Media de puntos por carrera', 'Puntos del constructor / carreras disputadas del calendario.', 6, mobile ? 240 : 425, 0, 'Denominador común: carreras disputadas. Incluye sprint.']
    ] : [
      ['evolution', 'La carrera por los puntos', 'Puntos de carrera acumulados; ' + (mobile ? 'los cinco líderes.' : 'los ocho líderes.'), 8, 350, mobile ? 5 : 8, 'Incluye puntos de sprint. Cada trazo se identifica por el nombre de su etiqueta final y por su muestra de color y trazo.'],
      ['winners', 'Quién gana', 'Reparto de victorias entre pilotos.', 4, 220, 6, 'Los cinco primeros y el resto. Los colores de las marcas identifican al equipo actual.'],
      ['points', 'Puntos totales · Top ' + (mobile ? 5 : 10), 'Incluye puntos de sprint. Orden por puntuación total.', 6, mobile ? 240 : 425, 0, ''],
      ['podiums', 'El peso de cada podio', 'Llegadas en P1, P2 y P3; la suma indica el total de podios.', 6, grouped, 0, ''],
      ['one-lap', 'A una vuelta', 'Poles y vueltas rápidas de los pilotos con más poles.', 6, grouped, 0, ''],
      ['poles-wins', 'Poles frente a victorias', 'Cada burbuja es un piloto; su tamaño representa puntos totales.', 6, 300, 5, 'Mínimo 3 poles. La diagonal es referencia de igualdad, no una tasa de conversión.'],
      ['average', 'Media de puntos por carrera', 'Puntos totales divididos por carreras terminadas.', 6, bar, 0, 'Incluye puntos de sprint. Solo pilotos con carreras terminadas.'],
      ['reliability', 'Llegar hasta el final', 'Carreras con posición final frente a carreras sin ella; porcentaje de participaciones.', 6, grouped, 0, 'Mínimo 20 carreras. Menor porcentaje sin terminar; empates por nombre. Sin terminar incluye abandonos y carreras sin participar: no se distinguen en los datos.'],
      ['penalties', 'Penalizaciones por gravedad', 'Avisos, sanciones leves y graves; la suma indica el total.', 6, grouped, 0, ''],
      ['conversion', 'Convertir la pole', 'Porcentaje de poles que terminaron en victoria para el mismo piloto.', 6, bar, 0, 'Mínimo 3 poles. La tasa usa poleWins / poles, no victorias / poles.'],
      ['hat-tricks', 'El fin de semana perfecto', 'Hat-tricks: victoria, pole y vuelta rápida en la misma carrera.', 6, bar, 0, ''],
      ['season-points', 'El impulso por temporada', 'Puntos totales de cada temporada de los pilotos líderes.', 6, grouped, 0, 'Incluye carrera y sprint. El desglose exclusivo de sprint no está disponible.']
    ];
    return rows.map(([id, title, description, span, height, count, note]) => ({ id, title, description, span, height, values: Array.from({ length: count }, (_, i) => i), note }));
  });
  protected readonly drivers = computed(() => this.overview()?.drivers.filter(entry => !isVacant(entry.driver.name)) ?? []);
  protected readonly isTeams = computed(() => this.typeSelected() === 'Equipos');
  protected readonly empty = computed(() => {
    const data = this.overview();
    return !data || data.summary.finishedRaces === 0 || (this.isTeams() ? data.teams.length === 0 : this.drivers().length === 0);
  });
  protected readonly palette = computed<StatisticsPalette>(() => {
    this.theme.isDarkTheme();
    const styles = getComputedStyle(document.documentElement);
    const token = (name: string) => styles.getPropertyValue('--' + name).trim();
    return {
      ink: token('ink'), soft: token('ink-soft'), rule: token('rule'), panel: token('panel'),
      up: token('sector-up'), down: token('sector-down'), best: token('sector-best'),
      gold: token('podium-1'), silver: token('podium-2'), bronze: token('podium-3')
    };
  });
  protected readonly cards = computed(() => {
    const data = this.overview();
    return data ? buildStatisticsCharts(data, this.isTeams(), this.mobile(), this.theme.isDarkTheme(), this.palette()) : [];
  });
  protected readonly hasTallCard = computed(() => this.cards().some(card => card.id === 'duels'));
  protected readonly keyFigures = computed(() => {
    const data = this.overview();
    if (!data) return [];
    const entries = this.isTeams() ? data.teams.map(entry => ({ ...entry, name: entry.team.name })) : this.drivers().map(entry => ({ ...entry, name: entry.driver.name }));
    const leader = entries[0];
    return [
      { label: 'Líder de puntos', value: leader?.totalPoints ?? 0, suffix: '', detail: (leader?.name ?? '—') + ' · Ventaja ' + data.summary.margin + ' pts' },
      { label: 'Victorias', value: entries.reduce((sum, entry) => sum + entry.victories, 0), suffix: '', detail: data.summary.distinctWinners + ' ganadores distintos' },
      { label: 'Pole → victoria', value: data.summary.poleWinRate, suffix: ' %', detail: 'Poles convertidas en victoria' },
      { label: 'Sin terminar', value: data.summary.dnfRate * 100, suffix: ' %', detail: 'Participaciones sin posición final' }
    ];
  });
  protected readonly remainingPoints = computed(() => {
    const entries = this.drivers().slice(this.mobile() ? 5 : 10);
    return {
      count: entries.length, height: entries.length * 38 + 45,
      data: { labels: entries.map(entry => entry.driver.name), datasets: [{ label: 'Puntos totales', data: entries.map(entry => entry.totalPoints), backgroundColor: entries.map(entry => teamMarkColors(this.theme.isDarkTheme())[entry.driver.team.name] ?? this.palette().soft), barThickness: 14 }] },
      text: entries.map(entry => entry.driver.name + ': ' + entry.totalPoints).join('; ')
    };
  });

  constructor() {
    const resize = (event: MediaQueryListEvent) => this.mobile.set(event.matches);
    const resizeDisclosures = (event: MediaQueryListEvent) => this.narrow.set(event.matches);
    this.media.addEventListener('change', resize);
    this.disclosureMedia.addEventListener('change', resizeDisclosures);
    this.destroyRef.onDestroy(() => {
      this.media.removeEventListener('change', resize);
      this.disclosureMedia.removeEventListener('change', resizeDisclosures);
      this.request?.unsubscribe();
    });
  }

  ngOnChanges(): void {
    const season = this.seasonSelected().number;
    if (season !== this.loadedSeason) this.load(season);
  }

  protected retry(): void {
    this.load(this.seasonSelected().number);
  }

  protected formatValue(value: number | null): string {
    return value === null ? '—' : value.toLocaleString('es-ES', { maximumFractionDigits: 1 });
  }

  protected isCardOpen(id: string, index: number): boolean {
    return !this.narrow() || (this.cardStates().get(id) ?? index < 2);
  }

  protected toggleCard(id: string, index: number): void {
    const open = this.isCardOpen(id, index);
    this.cardStates.update(states => new Map(states).set(id, !open));
  }

  private load(season: number): void {
    this.request?.unsubscribe();
    this.loadedSeason = season;
    this.loading.set(true);
    this.loadError.set(false);
    this.overview.set(null);
    this.request = this.cache.refreshOnPublish(() => this.api.getOverview(season)).subscribe({
      next: data => {
        this.overview.set(data);
        this.loading.set(false);
      },
      error: () => {
        this.loading.set(false);
        this.loadError.set(true);
      }
    });
  }
}
