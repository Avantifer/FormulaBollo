import { chartGridColor, chartLabelColor, colorsMappings, teamMarkColors } from './constants';
import { chartTeamColors } from '../testing/team-colors.fixture';

describe('Team chart colours', () => {
  it('reads team colours when computed styles enumerate no properties', () => {
    const values: Record<string, string> = {
      '--team-names': ' Ferrari, Red_Bull ',
      '--team-Ferrari': ' #123456 ',
      '--team-Red_Bull': '#abcdef'
    };
    spyOn(window, 'getComputedStyle').and.returnValue({
      length: 0,
      getPropertyValue: (name: string) => values[name] ?? ''
    } as CSSStyleDeclaration);

    expect({ ...colorsMappings() }).toEqual({ Ferrari: '#123456', 'Red Bull': '#abcdef' });
  });

  it('preserves explicit chart themes independently of the current root theme', () => {
    spyOn(window, 'getComputedStyle').and.throwError('Chart themes must not read CSS');
    const root = document.documentElement;
    const dark = root.classList.contains('dark');
    try {
      for (const activeDark of [false, true]) {
        root.classList.toggle('dark', activeDark);
        expect(chartLabelColor(false)).toBe('#4A525C');
        expect(chartGridColor(false)).toBe('#DEE1E5');
        expect(chartLabelColor(true)).toBe('#C3C8CF');
        expect(chartGridColor(true)).toBe('#2F353D');
      }
    } finally { root.classList.toggle('dark', dark); }
  });

  it('preserves every brand and its rounded 60% light mark', () => {
    const brands = colorsMappings();
    const light = teamMarkColors(false);
    for (const [team, color] of Object.entries(chartTeamColors)) {
      expect(brands[team]).withContext(team).toBe(color);
      const expected = '#' + [1, 3, 5].map(offset => Math.round(parseInt(color.slice(offset, offset + 2), 16) * .6).toString(16).padStart(2, '0')).join('');
      expect(light[team]).withContext(team).toBe(expected);
      expect(teamMarkColors(true)[team]).withContext(team).toBe(color);
    }
    // This historical CSS alias was never a chart-team name.
    expect(brands['Alfa Romeo Racing']).toBeUndefined();
    expect(brands['Unknown team']).toBeUndefined();
    expect(brands['toString']).toBeUndefined();
  });

  it('reads CSS at use time, including after a token changes', () => {
    const root = document.documentElement;
    root.style.setProperty('--team-Ferrari', '#123456');
    try {
      expect(colorsMappings()['Ferrari']).toBe('#123456');
      expect(teamMarkColors(false)['Ferrari']).toBe('#0b1f34');
    } finally { root.style.removeProperty('--team-Ferrari'); }
    expect(colorsMappings()['Ferrari']).toBe(chartTeamColors['Ferrari']);
  });
});
