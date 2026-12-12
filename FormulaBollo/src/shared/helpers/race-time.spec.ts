import { raceStatusLabel } from './race-time';

describe('raceStatusLabel', () => {
  const now = new Date('2025-10-20T12:00:00Z');

  for (const [dateStart, expected] of [
    ['2025-10-19T23:59:59', 'Pendiente'],
    ['2025-10-20T00:00:00', 'Próxima'],
    ['2025-10-21T00:00:00', 'Próxima'],
  ]) {
    it(`labels an unfinished race on ${dateStart} as ${expected}`, () => {
      expect(raceStatusLabel({ dateStart, finished: 0 }, now)).toBe(expected);
    });
  }

  it('uses today in Madrid when UTC is still on the previous day', () => {
    expect(raceStatusLabel({ dateStart: '2025-10-19T23:59:59', finished: 0 },
      new Date('2025-10-19T23:30:00Z'))).toBe('Pendiente');
  });

  it('uses local picker fields for Date inputs', () => {
    expect(raceStatusLabel({ dateStart: new Date(2025, 9, 19, 23, 59), finished: 0 }, now)).toBe('Pendiente');
    expect(raceStatusLabel({ dateStart: new Date(2025, 9, 20), finished: 0 }, now)).toBe('Próxima');
  });

  it('keeps completed races completed regardless of their day', () => {
    for (const dateStart of ['2025-10-19T00:00:00', '2025-10-20T00:00:00', '2025-10-21T00:00:00']) {
      expect(raceStatusLabel({ dateStart, finished: 1 }, now)).toBe('Completada');
    }
  });

  it('defaults now to the current date', () => {
    jasmine.clock().install();
    try {
      jasmine.clock().mockDate(new Date('2025-10-19T23:30:00Z'));
      expect(raceStatusLabel({ dateStart: '2025-10-19T23:59:59', finished: 0 })).toBe('Pendiente');
    } finally {
      jasmine.clock().uninstall();
    }
  });
});
