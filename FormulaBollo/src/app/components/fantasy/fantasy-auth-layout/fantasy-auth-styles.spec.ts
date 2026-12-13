describe('Shared Fantasy auth styles', () => {
  // Original utilities are a frozen reference for the extracted classes.
  const cases = [
    ['h1', 'auth-title', 'my-3 font-display text-[34px] leading-[1.05] font-bold uppercase tracking-[.015em] md:text-[40px]'],
    ['input', 'auth-input pr-14!', 'h-12! w-full min-w-0 pr-14! text-base! aria-invalid:border-sector-down! md:text-sm!'],
    ['button', 'auth-primary auth-submit aria-disabled:cursor-wait', 'flex min-h-12 w-full cursor-pointer items-center justify-between gap-3 rounded-row border border-fantasy bg-fantasy px-4 py-3 text-sm font-semibold text-on-fantasy enabled:hover:brightness-90 disabled:cursor-not-allowed disabled:border-dashed disabled:border-ink-soft disabled:bg-panel-alt disabled:text-ink-soft aria-disabled:cursor-wait'],
    ['div', 'auth-alert auth-success', 'mb-[23px] flex gap-[11px] rounded-panel border border-rule border-l-[6px] border-l-sector-up bg-panel px-3.5 py-[13px] text-(length:--text-xs) [&>i]:mt-[3px] [&>i]:text-sector-up [&_p]:mt-[5px] [&_p]:text-xs [&_p]:text-ink-soft'],
    ['a', 'auth-link mt-4', 'mt-4 inline-flex min-h-11 cursor-pointer items-center gap-2 text-(length:--text-xs) text-fantasy-text hover:underline hover:underline-offset-4'],
    ['p', 'my-4 mt-2 auth-field-error', 'my-4 mt-2 flex items-baseline gap-[7px] text-xs text-sector-down']
  ];

  for (const width of [320, 767, 768, 1296]) {
    it(`preserves computed styles, importance and state variants at ${width}px in both themes`, () => {
      const styles = Array.from(document.styleSheets).flatMap(sheet => {
        try { return Array.from(sheet.cssRules, rule => rule.cssText).filter(rule => !rule.startsWith('@import')); }
        catch { return []; }
      }).join('\n');
      const frame = document.createElement('iframe');
      frame.style.width = width + 'px';
      document.body.append(frame);
      try {
        const doc = frame.contentDocument!;
        doc.head.innerHTML = '<style>' + styles + '</style>';
        const view = frame.contentWindow!;
        const snapshot = (element: Element) => {
          const css = view.getComputedStyle(element);
          return Object.fromEntries(Array.from(css).filter(property => !property.startsWith('--'))
            .map(property => [property, css.getPropertyValue(property)]));
        };
        for (const dark of [false, true]) {
          doc.documentElement.classList.toggle('dark', dark);
          for (const [tag, shared, original] of cases) {
            const elements = [shared, original].map(classes => {
              const parent = doc.createElement('div');
              parent.style.width = '280px';
              const element = doc.createElement(tag);
              element.className = classes;
              if (tag !== 'input') element.innerHTML = '<i>Icon</i><div><strong>Title</strong><p>Detail</p></div>';
              parent.append(element); doc.body.append(parent);
              return element;
            });
            try {
              for (const state of ['normal', 'invalid', 'disabled', 'pending']) {
                for (const element of elements) {
                  element.toggleAttribute('disabled', state === 'disabled');
                  element.setAttribute('aria-invalid', String(state === 'invalid'));
                  element.setAttribute('aria-disabled', String(state === 'pending'));
                }
                const actual = [elements[0], ...Array.from(elements[0].querySelectorAll('*'))];
                const expected = [elements[1], ...Array.from(elements[1].querySelectorAll('*'))];
                actual.forEach((element, index) => {
                  expect(snapshot(element)).withContext(`${shared}/${dark}/${state}/${index}`).toEqual(snapshot(expected[index]));
                });
              }
            } finally { elements.forEach(element => element.parentElement!.remove()); }
          }
        }
      } finally { frame.remove(); }
    });
  }
});
