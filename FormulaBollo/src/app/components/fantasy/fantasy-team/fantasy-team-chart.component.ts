import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { ChartModule } from 'primeng/chart';
import { DialogModule } from 'primeng/dialog';
import { SkeletonModule } from 'primeng/skeleton';
import { getLineChartOptions } from '../../../constants';
import { candidateName, chartDescription, formatDecimals, formatMoney } from './fantasy-team.helpers';
import { ChartView } from './fantasy-team-chart.models';

@Component({
  selector: 'app-fantasy-team-chart',
  imports: [ChartModule, DialogModule, SkeletonModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './fantasy-team-chart.component.html',
  styleUrl: './fantasy-team.component.scss',
  styles: ':host { display: contents; }'
})
export class FantasyTeamChartComponent {
  readonly chart = input.required<ChartView>();
  readonly lineChartOptions = input.required<ReturnType<typeof getLineChartOptions>>();
  readonly closed = output<void>();
  readonly tabChanged = output<ChartView['tab']>();
  readonly tabKeydown = output<{ event: KeyboardEvent; tab: ChartView['tab'] }>();
  protected readonly selectedData = computed(() => {
    const view = this.chart();
    return view.tab === 'points' ? view.points : view.prices;
  });
  protected readonly candidateName = candidateName;
  protected readonly chartDescription = chartDescription;
  protected readonly formatMoney = formatMoney;
  protected readonly decimals = formatDecimals;
}
