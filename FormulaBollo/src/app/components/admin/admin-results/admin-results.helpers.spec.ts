import { Driver } from '../../../../shared/models/driver';
import { Position } from '../../../../shared/models/position';
import { Result } from '../../../../shared/models/result';
import { buildResultRows, loadResultSelections, validateResultDrivers } from './admin-results.helpers';

describe('admin result selections', () => {
  const first = { id: 1, name: 'Primero' } as Driver;
  const second = { id: 2, name: 'Segundo' } as Driver;
  const position = new Position(42, 3, 15);

  it('loads sparse positions and retirements without sharing cached positions', () => {
    const stored = [{ driver: first, position }, { driver: second, position: null }] as Result[];
    const loaded = loadResultSelections(stored);
    expect(loaded.drivers.length).toBe(20);
    expect(loaded.drivers[0]).toBeNull();
    expect(loaded.drivers[2]).toBe(first);
    expect(loaded.retired).toEqual([second]);
    expect(loaded.isNewRace).toBeFalse();
    expect(loaded.positions.get(2)).toEqual({ ...position });
    expect(loaded.positions.get(2)).not.toBe(position);
    loaded.positions.get(2)!.points = 0;
    expect(position.points).toBe(15);
  });

  it('starts an empty grid for a new race', () => {
    const loaded = loadResultSelections([]);
    expect(loaded.drivers).toEqual(new Array(20).fill(null));
    expect(loaded.retired).toEqual([]);
    expect(loaded.positions.size).toBe(0);
    expect(loaded.isNewRace).toBeTrue();
  });

  it('compacts gaps only for new grids and appends nonempty retirements', () => {
    const rows = buildResultRows([null, first, null, second], [null, first], new Map(), true);
    expect(rows).toEqual([
      { driver: first, position: { id: 1, positionNumber: 1, points: 0 } },
      { driver: second, position: { id: 2, positionNumber: 2, points: 0 } },
      { driver: first, position: null }
    ]);
  });

  it('preserves loaded ids, points and gaps and copies submitted positions', () => {
    const positions = new Map([[2, position]]);
    const rows = buildResultRows([null, null, first, null, second], [], positions, false);
    expect(rows).toEqual([
      { driver: first, position: { ...position } }, { driver: second, position: { id: 5, positionNumber: 5, points: 0 } }
    ]);
    expect(rows[0].position).not.toBe(position);
    expect(buildResultRows([null, null, first, null, second], [], positions, false)).toEqual(rows);
  });

  it('requires a driver and rejects duplicates across both lists', () => {
    expect(validateResultDrivers([null], [], true).message).toBe('Debes seleccionar al menos un piloto');
    expect(validateResultDrivers([first], [first], true)).toEqual({
      valid: false, message: 'El piloto Primero está duplicado'
    });
    expect(validateResultDrivers([first, first], [], true).valid).toBeFalse();
    expect(validateResultDrivers([], [second, second], true).valid).toBeFalse();
  });

  it('checks pole before fastest lap and accepts flags on retired drivers', () => {
    expect(validateResultDrivers([first], [], false, second, second).message)
      .toBe('El piloto con la pole debe estar en la parrilla o en la lista de pilotos que no terminaron');
    expect(validateResultDrivers([first], [], false, first, second).message)
      .toBe('El piloto con la vuelta rápida debe estar en la parrilla o en la lista de pilotos que no terminaron');
    expect(validateResultDrivers([first], [second], false, second, first)).toEqual({ valid: true, message: '' });
    expect(validateResultDrivers([first], [], true, second, second).valid).toBeTrue();
  });
});
