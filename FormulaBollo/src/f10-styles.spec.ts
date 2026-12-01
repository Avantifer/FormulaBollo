describe('F10 global browser styles', () => {
  let host: HTMLElement;
  beforeEach(() => {
    host = document.createElement('div'); document.body.append(host);
    host.innerHTML = '<header class="fantasyHeader"><button>Menú</button></header><main><button>Equipo</button></main><footer><button>Ayuda</button></footer><aside class="welcome"><button>Entrar</button></aside><div class="zone-dark"><button>Más</button></div><div class="bg-pit"><button>Acción</button></div>';
  });
  afterEach(() => { host.remove(); document.documentElement.classList.remove('dark'); });
  const color = (element: Element, value: string) => {
    const probe = document.createElement('span'); probe.style.color = value; element.append(probe);
    const result = getComputedStyle(probe).color; probe.remove(); return result;
  };
  for (const dark of [false, true]) {
    it(`S54 Fantasy focus reaches body overlays in ${dark ? 'dark' : 'light'} theme and league focus stays red`, () => {
      document.documentElement.classList.toggle('dark', dark);
      const overlay = document.createElement('button'); document.body.append(overlay);
      try {
        expect(color(overlay, 'var(--focus)')).toBe(color(overlay, 'var(--fantasy-text)'));
        expect(color(host.querySelector('main button')!, 'var(--focus)')).toBe(color(overlay, 'var(--fantasy-text)'));
        host.querySelector('header')!.classList.remove('fantasyHeader');
        expect(color(overlay, 'var(--focus)')).toBe(dark ? 'rgb(255, 93, 82)' : 'rgb(225, 6, 0)');
      } finally { overlay.remove(); }
    });
    for (const selector of ['header', 'footer', '.zone-dark', '.welcome', '.bg-pit']) {
      it(`S54 ${selector} has a contrasting blue focus ring in Fantasy ${dark ? 'dark' : 'light'}`, () => {
        document.documentElement.classList.toggle('dark', dark);
        const button = host.querySelector(selector + ' button')!;
        expect(color(button, 'var(--focus)')).toBe('rgb(110, 160, 255)');
      });
    }
  }
  it('S76 the last emitted primeicons face uses swap and resolves its packaged font', async () => {
    const faces: CSSFontFaceRule[] = [];
    function visit(rules: CSSRuleList): void {
      for (const rule of Array.from(rules)) {
        if (rule instanceof CSSFontFaceRule && rule.style.fontFamily.replace(/["']/g, '') === 'primeicons') faces.push(rule);
        else if ('cssRules' in rule) visit((rule as CSSGroupingRule).cssRules);
      }
    }
    for (const sheet of Array.from(document.styleSheets)) {
      try { visit(sheet.cssRules); } catch { /* Cross-origin styles do not belong to the app bundle. */ }
    }
    expect(faces.length).toBeGreaterThan(0);
    const face = faces.at(-1);
    expect(face?.style.getPropertyValue('font-display')).toBe('swap');
    expect(face?.style.getPropertyValue('src')).toMatch(/\.woff2?/);
    const fonts = await document.fonts.load('16px primeicons', '\ue900');
    expect(fonts.length).toBeGreaterThan(0);
    expect(fonts.every(font => font.status === 'loaded')).toBeTrue();
  });
});
