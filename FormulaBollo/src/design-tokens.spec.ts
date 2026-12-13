import { teamMarkColors } from './app/constants';
import { chartTeamColors } from './testing/team-colors.fixture';
import { buildRecordsChart } from './app/components/statistics/records/records.charts';
import { recordsFixture } from './app/components/statistics/statistics.fixture';

describe('Design tokens', () => {
  const tokens = [
    'canvas', 'panel', 'panel-alt', 'rule', 'ink', 'ink-soft', 'pit', 'on-pit',
    'accent', 'on-accent', 'accent-text', 'fantasy', 'on-fantasy', 'fantasy-text',
    'sector-up', 'sector-down', 'sector-best', 'sector-flat', 'warn', 'focus'
  ];
  const contrastPairs = [
    ['ink', 'canvas'],
    ['ink', 'panel'],
    ['ink-soft', 'panel'],
    ['ink-soft', 'canvas'],
    ['accent-text', 'canvas'],
    ['accent-text', 'panel'],
    ['on-accent', 'accent'],
    ['on-pit', 'pit'],
    ['sector-up', 'panel'],
    ['sector-down', 'panel'],
    ['sector-best', 'panel'],
    ['sector-flat', 'panel'],
    ['warn', 'panel'],
    ['fantasy-text', 'panel'],
    ['on-fantasy', 'fantasy']
  ];

  function luminance(hex: string): number {
    const value = hex.slice(1);
    const expanded = value.length === 3 ? [...value].map(channel => channel + channel).join('') : value;
    const channels = [0, 2, 4].map(offset => {
      const channel = parseInt(expanded.slice(offset, offset + 2), 16) / 255;
      return channel <= 0.04045 ? channel / 12.92 : ((channel + 0.055) / 1.055) ** 2.4;
    });
    return channels[0] * 0.2126 + channels[1] * 0.7152 + channels[2] * 0.0722;
  }

  function contrast(foreground: string, background: string): number {
    const first = luminance(foreground);
    const second = luminance(background);
    return (Math.max(first, second) + 0.05) / (Math.min(first, second) + 0.05);
  }

  afterEach(() => {
    document.documentElement.classList.remove('dark');
  });

  function paintedHex(value: string): string {
    const context = document.createElement('canvas').getContext('2d')!;
    context.fillStyle = value;
    context.fillRect(0, 0, 1, 1);
    return '#' + Array.from(context.getImageData(0, 0, 1, 1).data).slice(0, 3)
      .map(channel => channel.toString(16).padStart(2, '0')).join('');
  }

  for (const mode of ['light', 'dark']) {
    describe(mode, () => {
      beforeEach(() => {
        document.documentElement.classList.toggle('dark', mode === 'dark');
      });

      for (const [team, brand] of Object.entries(chartTeamColors)) {
        it(`paints accessible ${team} panel marks and preserves its header brand`, () => {
          const name = team.replaceAll(' ', '_');
          const host = document.createElement('div');
          host.innerHTML = `<div class="points-track"><span class="bg-${name}"></span></div><span class="team-rule bg-${name}"></span><i class="border-${name}"></i><i class="color-${name}"></i><header class="bg-${name} on-${name}"></header><div class="bg-pit"><span class="bg-${name}"></span></div>`;
          document.body.append(host);
          try {
            const root = getComputedStyle(document.documentElement);
            const marks = [
              getComputedStyle(host.querySelector('.points-track span')!).backgroundColor,
              getComputedStyle(host.querySelector('.team-rule')!).backgroundColor,
              getComputedStyle(host.querySelectorAll('i')[0]).borderLeftColor,
              getComputedStyle(host.querySelectorAll('i')[1]).color
            ];
            const data = recordsFixture();
            data.victoryProgress.series[0].driver.team.name = team;
            const chart = buildRecordsChart(data.victoryProgress, data.seasons, false, {
              ink: '#14171B', soft: '#4A525C', rule: '#DEE1E5', panel: '#FFFFFF', pending: '#F6F7F8'
            }, mode === 'dark');
            marks.push(chart.data.datasets[0].borderColor as string);
            for (const mark of marks) expect(paintedHex(mark)).toBe(teamMarkColors(mode === 'dark')[team]);
            if (mode === 'light') {
              for (const mark of marks) {
                for (const surface of ['panel', 'panel-alt', 'rule']) {
                  expect(contrast(paintedHex(mark), root.getPropertyValue(`--${surface}`).trim()))
                    .withContext(`${team}/${mark}/${surface}`).toBeGreaterThanOrEqual(3);
                }
              }
            } else {
              for (const mark of marks) expect(paintedHex(mark)).toBe(brand);
            }
            expect(paintedHex(getComputedStyle(host.querySelector('header')!).backgroundColor)).toBe(brand);
            expect(paintedHex(getComputedStyle(host.querySelector('.bg-pit span')!).backgroundColor)).toBe(brand);
          } finally { host.remove(); }
        });
      }

      it('defines every semantic token', () => {
        const styles = getComputedStyle(document.documentElement);
        for (const token of tokens) {
          expect(styles.getPropertyValue(`--${token}`).trim()).withContext(token).not.toBe('');
        }
      });

      it('meets WCAG AA contrast for text pairs', () => {
        const styles = getComputedStyle(document.documentElement);
        for (const [foreground, background] of contrastPairs) {
          const ratio = contrast(
            styles.getPropertyValue(`--${foreground}`).trim(),
            styles.getPropertyValue(`--${background}`).trim()
          );
          expect(ratio).withContext(`${foreground}/${background}`).toBeGreaterThanOrEqual(4.5);
        }
      });

      it('does not define obsolete brand color tokens', () => {
        const styles = getComputedStyle(document.documentElement);
        for (const name of ['principal', 'fantasy-principal']) {
          for (const shade of ['', '-dark', '-darkest']) {
            const token = `--color-${name}${shade}`;
            expect(styles.getPropertyValue(token).trim()).withContext(token).toBe('');
          }
        }
      });
    });
  }
});
