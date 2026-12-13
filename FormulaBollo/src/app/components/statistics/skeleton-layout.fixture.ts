export async function layoutSnapshot(html: string, width: number, selectors: string[]): Promise<number[][]> {
  const styles = Array.from(document.styleSheets).flatMap(sheet => {
    try { return Array.from(sheet.cssRules, rule => rule.cssText).filter(rule => !rule.startsWith('@import')); }
    catch { return []; }
  }).join('\n');
  const frame = document.createElement('iframe');
  Object.assign(frame.style, { width: width + 'px', height: '20000px', border: '0' });
  document.body.append(frame);
  try {
    const doc = frame.contentDocument!;
    doc.documentElement.innerHTML = '<head><style>' + styles + '</style></head><body>' + html + '</body>';
    void doc.body.offsetHeight;
    await doc.fonts.ready;
    return selectors.map(selector => Array.from(doc.querySelectorAll<HTMLElement>(selector), element => element.offsetHeight));
  } finally { frame.remove(); }
}
