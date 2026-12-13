import { FantasyPricesDriver } from '../../../../shared/models/fantasyPricesDriver';
import { FantasyPricesTeam } from '../../../../shared/models/fantasyPricesTeam';
import {
  bestValueId, Candidate, candidateId, candidateName, formatMoney, isDriver, Outcome,
  outcomeOf, pointsPerMillion, PriceBand, priceBand, SlotRef, SortKey, sortCandidates, TeamState
} from './fantasy-team.helpers';

export interface CandidateRow {
  item: Candidate;
  id: number;
  name: string;
  detail: string;
  image: string;
  teamName: string;
  price: number;
  points: number;
  ppm: number;
  diff: number;
  best: boolean;
  inTeam: boolean;
  outcome: Outcome | null;
  priceDelta: number | null;
  pointsDelta: number | null;
  state: 'add' | 'swap' | 'in-team' | 'no-fit';
  actionLabel: string;
  actionAriaLabel: string;
  diffClass: string;
  diffArrow: string;
  pointsDeltaText: string;
}

interface CandidateOptions {
  slot: SlotRef;
  team: TeamState;
  drivers: FantasyPricesDriver[];
  teams: FantasyPricesTeam[];
  query: string;
  band: PriceBand | 'all';
  sortKey: SortKey;
  descending: boolean;
  panelTitle: string;
}

export const candidateImage = (item: Candidate): string => isDriver(item) ? item.driver.driverImage : item.team.carImage;
export const candidateTeamName = (item: Candidate): string => isDriver(item) ? item.driver.team.name : item.team.name;

const plain = (text: string): string => text.normalize('NFD').replace(/[̀-ͯ]/g, '').toLowerCase();
const ACTION_LABELS: Record<CandidateRow['state'], string> = {
  'in-team': 'En tu equipo', 'no-fit': 'No cabe', swap: 'Cambiar', add: 'Añadir'
};

function actionAriaLabel(state: CandidateRow['state'], name: string, outcome: Outcome | null, panelTitle: string): string {
  if (state === 'in-team') return name + ': ya está en tu equipo';
  if (state === 'no-fit') return name + ': no cabe, te pasas por ' + formatMoney(-outcome!.remainingAfter);
  if (state === 'swap') return 'Cambiar por ' + name;
  return 'Añadir a ' + panelTitle.replace('Elegir ', '') + ': ' + name;
}

function rowState(inTeam: boolean, outcome: Outcome | null, current: Candidate | undefined): CandidateRow['state'] {
  if (inTeam) return 'in-team';
  if (!outcome!.fits) return 'no-fit';
  return current ? 'swap' : 'add';
}

function priceTrend(diff: number): Pick<CandidateRow, 'diffClass' | 'diffArrow'> {
  if (diff > 0) return { diffClass: 'text-sector-up', diffArrow: '↗' };
  if (diff < 0) return { diffClass: 'text-sector-down', diffArrow: '↘' };
  return { diffClass: 'text-sector-flat', diffArrow: '→' };
}

function pointsDeltaText(delta: number | null): string {
  const absolute = Math.abs(delta ?? 0);
  if (delta !== null && delta > 0) return '+' + absolute;
  if (delta !== null && delta < 0) return '−' + absolute;
  return String(absolute);
}

export function buildCandidateRows(options: CandidateOptions): CandidateRow[] {
  const { slot, team, drivers, teams, band, sortKey, descending, panelTitle } = options;
  const query = options.query.trim();
  const pool = slot.kind === 'team' ? teams : drivers;
  const filtered = pool.filter(item => (!query || plain(candidateName(item)).includes(plain(query)))
    && (band === 'all' || priceBand(item.price) === band));
  const chosen = new Set((slot.kind === 'driver' ? team.drivers : team.teams).filter(Boolean).map(item => candidateId(item!)));
  const current = slot.kind === 'driver' ? team.drivers[slot.index] : team.teams[slot.index];
  const bestId = bestValueId(pool);
  return sortCandidates(filtered, sortKey, descending).map(item => {
    const inTeam = chosen.has(candidateId(item));
    const outcome = inTeam ? null : outcomeOf(team, slot, item, drivers, teams);
    const state = rowState(inTeam, outcome, current);
    const name = candidateName(item);
    const diff = item.fantasyInfo.differencePrice;
    const pointsDelta = current && !inTeam ? item.fantasyInfo.totalPoints - current.fantasyInfo.totalPoints : null;
    return {
      item, id: candidateId(item), name, detail: isDriver(item) ? item.driver.team.name : '',
      image: candidateImage(item), teamName: candidateTeamName(item), price: item.price, points: item.fantasyInfo.totalPoints,
      ppm: pointsPerMillion(item), diff, best: candidateId(item) === bestId, inTeam, outcome,
      priceDelta: current && !inTeam ? item.price - current.price : null,
      pointsDelta, state, actionLabel: ACTION_LABELS[state], actionAriaLabel: actionAriaLabel(state, name, outcome, panelTitle),
      ...priceTrend(diff), pointsDeltaText: pointsDeltaText(pointsDelta)
    };
  });
}

export const SORT_OPTIONS: { key: SortKey; label: string }[] = [
  { key: 'points', label: 'Puntos' },
  { key: 'price', label: 'Precio' },
  { key: 'ppm', label: 'Puntos por M' },
  { key: 'diff', label: 'Variación' },
  { key: 'name', label: 'Nombre' }
];

export const BAND_OPTIONS: { key: PriceBand | 'all'; label: string }[] = [
  { key: 'all', label: 'Todos' },
  { key: 'low', label: 'Menos de $10M' },
  { key: 'mid', label: '$10M a $20M' },
  { key: 'high', label: 'Más de $20M' }
];

