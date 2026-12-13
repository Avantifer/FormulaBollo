import { ChartData } from 'chart.js';
import { Candidate } from './fantasy-team.helpers';

export interface ChartView {
  item: Candidate;
  tab: 'points' | 'prices';
  loading: boolean;
  points: ChartData<'line'> | null;
  prices: ChartData<'line'> | null;
  best: number;
  average: number;
  start: number;
  max: number;
}

