import { FantasyPricesDriver } from '../../../../shared/models/fantasyPricesDriver';
import { FantasyPricesTeam } from '../../../../shared/models/fantasyPricesTeam';
import { emptyTeam } from './fantasy-team.helpers';
import { buildCandidateRows } from './fantasy-candidates.helpers';

describe('fantasy candidate rows', () => {
  const driver = (id: number, name: string, price: number, points = 10, diff = 0) => ({
    driver: { id, name, driverImage: 'driver.webp', team: { name: 'Ferrari' } },
    price, fantasyInfo: { totalPoints: points, differencePrice: diff }
  }) as FantasyPricesDriver;
  const drivers = [driver(1, 'Álex', 10_000_000, 30, 2), driver(2, 'Bruno', 5_000_000, 20, -1), driver(3, 'Caro', 90_000_000)];
  const teams = [{ team: { id: 1, name: 'Ferrari', carImage: 'car.webp' }, price: 1_000_000,
    fantasyInfo: { totalPoints: 5, differencePrice: 0 } }] as FantasyPricesTeam[];
  const options = () => ({ slot: { kind: 'driver', index: 0 } as const, team: emptyTeam(), drivers, teams,
    query: '', band: 'all' as const, sortKey: 'points' as const, descending: true, panelTitle: 'Elegir Piloto 1' });

  it('filters names without accents and keeps best value based on the full pool', () => {
    const rows = buildCandidateRows({ ...options(), query: ' alex ' });
    expect(rows.map(row => row.name)).toEqual(['Álex']);
    expect(rows[0].best).toBeFalse();
    expect(rows[0].actionLabel).toBe('Añadir');
    expect(rows[0].actionAriaLabel).toBe('Añadir a Piloto 1: Álex');
    expect(rows[0].diffArrow).toBe('↗');
  });

  it('sorts a filtered copy without changing the pool', () => {
    const rows = buildCandidateRows({ ...options(), band: 'low', sortKey: 'price', descending: false });
    expect(rows.map(row => row.id)).toEqual([2]);
    expect(rows[0].best).toBeTrue();
    expect(rows[0].diffClass).toBe('text-sector-down');
    expect(rows[0].diffArrow).toBe('↘');
    expect(drivers.map(item => item.driver.id)).toEqual([1, 2, 3]);
  });

  it('distinguishes selected, unaffordable and replacement actions with exact labels', () => {
    const team = emptyTeam();
    team.drivers[0] = drivers[0];
    const rows = buildCandidateRows({ ...options(), team, panelTitle: 'Cambiar Piloto 1' });
    expect(rows[0].state).toBe('in-team');
    expect(rows[0].outcome).toBeNull();
    expect(rows[0].actionAriaLabel).toBe('Álex: ya está en tu equipo');
    expect(rows[1].state).toBe('swap');
    expect(rows[1].actionLabel).toBe('Cambiar');
    expect(rows[1].actionAriaLabel).toBe('Cambiar por Bruno');
    expect(rows[1].priceDelta).toBe(-5_000_000);
    expect(rows[1].pointsDeltaText).toBe('−10');
    expect(rows[2].state).toBe('no-fit');
    expect(rows[2].actionLabel).toBe('No cabe');
    expect(rows[2].actionAriaLabel).toBe('Caro: no cabe, te pasas por $10M');
    expect(team.drivers[0]).toBe(drivers[0]);
  });

  it('uses the team pool, images and flat price marker for team slots', () => {
    const rows = buildCandidateRows({ ...options(), slot: { kind: 'team', index: 0 }, panelTitle: 'Elegir Equipo 1' });
    expect(rows.length).toBe(1);
    expect(rows[0].name).toBe('Ferrari');
    expect(rows[0].detail).toBe('');
    expect(rows[0].image).toBe('car.webp');
    expect(rows[0].diffArrow).toBe('→');
    expect(rows[0].actionAriaLabel).toBe('Añadir a Equipo 1: Ferrari');
  });

  it('formats positive and zero points differences without adding a sign to zero', () => {
    const team = emptyTeam();
    team.drivers[0] = drivers[1];
    let rows = buildCandidateRows({ ...options(), team });
    expect(rows[0].pointsDeltaText).toBe('+10');
    expect(rows[0].image).toBe('driver.webp');
    expect(rows[0].teamName).toBe('Ferrari');
    team.drivers[0] = driver(4, 'Igual', 5_000_000, 30);
    rows = buildCandidateRows({ ...options(), team });
    expect(rows[0].pointsDeltaText).toBe('0');
  });
});
