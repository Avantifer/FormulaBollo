import { ChangeDetectionStrategy, Component, computed, inject, input, model, output } from '@angular/core';
import { ImageVariantsDirective } from '../../../../shared/directives/image-variants.directive';
import { SpaceToUnderscorePipe } from '../../../../shared/pipes/spaceToUnderscore.pipe';
import { ImageService } from '../../../../shared/services/image.service';
import { BAND_OPTIONS, CandidateRow, SORT_OPTIONS } from './fantasy-candidates.helpers';
import { Candidate, formatDecimals, formatMoney, formatSignedMoney, PriceBand, SlotRef, SortKey } from './fantasy-team.helpers';

export interface CandidatePickerView {
  slot: SlotRef;
  title: string;
  slotLabel: string;
  current: { filled: boolean; name: string; price: number | null } | undefined;
  nextLabel: string;
  poolSize: number;
  missingCount: number;
  remaining: number;
  averagePerSlot: number;
  counts: Record<PriceBand | 'all', number>;
  rows: CandidateRow[];
}

@Component({
  selector: 'section[appFantasyCandidatePicker]',
  imports: [ImageVariantsDirective, SpaceToUnderscorePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './fantasy-candidate-picker.component.html',
  styleUrl: './fantasy-team.component.scss'
})
export class FantasyCandidatePickerComponent {
  readonly view = input.required<CandidatePickerView>();
  readonly query = model.required<string>();
  readonly band = model.required<PriceBand | 'all'>();
  readonly sortKey = input.required<SortKey>();
  readonly descending = input.required<boolean>();
  readonly sortChanged = output<SortKey>();
  readonly sortRequested = output<SortKey>();
  readonly orderFlipped = output<void>();
  readonly selected = output<CandidateRow>();
  readonly chartOpened = output<Candidate>();

  protected readonly candidateSingular = computed(() => this.view().slot.kind === 'driver' ? 'piloto' : 'equipo');
  protected readonly candidatePlural = computed(() => this.view().slot.kind === 'driver' ? 'pilotos' : 'equipos');
  protected readonly searchPlaceholder = computed(() => 'Busca un ' + this.candidateSingular() + '...');
  protected readonly missingSlotLabel = computed(() => this.view().missingCount === 1 ? 'casilla vacía' : 'casillas vacías');
  protected readonly orderLabel = computed(() => this.descending()
    ? 'Orden descendente, pulsa para invertir' : 'Orden ascendente, pulsa para invertir');
  protected readonly emptyPoolMessage = computed(() => this.view().poolSize
    ? 'Ningún resultado con estos filtros.' : 'No hay precios para esta carrera.');
  protected readonly imageService = inject(ImageService);
  protected readonly sortOptions = SORT_OPTIONS;
  protected readonly bandOptions = BAND_OPTIONS;
  protected readonly formatMoney = formatMoney;
  protected readonly formatSignedMoney = formatSignedMoney;
  protected readonly decimals = formatDecimals;
}
