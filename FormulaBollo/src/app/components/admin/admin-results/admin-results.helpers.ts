import { Driver } from '../../../../shared/models/driver';
import { Position } from '../../../../shared/models/position';
import { Result } from '../../../../shared/models/result';
import { Sprint } from '../../../../shared/models/sprint';

export interface ResultSelections {
  drivers: (Driver | null)[];
  retired: (Driver | null)[];
  positions: Map<number, Position>;
  isNewRace: boolean;
}

export function loadResultSelections(rows: (Result | Sprint)[]): ResultSelections {
  const drivers: (Driver | null)[] = new Array(20).fill(null);
  const retired: (Driver | null)[] = [];
  const positions = new Map<number, Position>();
  for (const row of rows) {
    if (row.position) {
      const index = row.position.positionNumber - 1;
      drivers[index] = row.driver;
      positions.set(index, { ...row.position });
    } else {
      retired.push(row.driver);
    }
  }
  return { drivers, retired, positions, isNewRace: rows.length === 0 };
}

export function validateResultDrivers(drivers: (Driver | null)[], retired: (Driver | null)[],
  sprint: boolean, pole?: Driver, fastlap?: Driver): { valid: boolean; message: string } {
  const selected = [...drivers, ...retired];
  if (!selected.some(driver => driver)) {
    return { valid: false, message: 'Debes seleccionar al menos un piloto' };
  }
  const selectedIds = new Set<number>();
  for (const driver of selected) {
    if (driver) {
      if (selectedIds.has(driver.id)) {
        return { valid: false, message: `El piloto ${driver.name} está duplicado` };
      }
      selectedIds.add(driver.id);
    }
  }
  if (!sprint) {
    for (const [driver, flag] of [[pole, 'pole'], [fastlap, 'vuelta rápida']] as const) {
      if (driver && !selectedIds.has(driver.id)) {
        return { valid: false,
          message: `El piloto con la ${flag} debe estar en la parrilla o en la lista de pilotos que no terminaron` };
      }
    }
  }
  return { valid: true, message: '' };
}

export function buildResultRows(drivers: (Driver | null)[], retired: (Driver | null)[],
  positions: ReadonlyMap<number, Position>, isNewRace: boolean): { driver: Driver; position: Position | null }[] {
  const rows: { driver: Driver; position: Position | null }[] = [];
  drivers.forEach((driver, index) => {
    if (!driver) return;
    // New grids compact gaps; loaded grids keep their original position ids and numbers.
    const number = isNewRace ? rows.length + 1 : index + 1;
    const position = positions.get(index) ?? new Position(number, number, 0);
    rows.push({ driver, position: { ...position } });
  });
  for (const driver of retired) {
    if (driver) rows.push({ driver, position: null });
  }
  return rows;
}
