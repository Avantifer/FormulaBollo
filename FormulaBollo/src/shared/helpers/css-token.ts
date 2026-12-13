export function readCssToken(name: string, styles = getComputedStyle(document.documentElement)): string {
  return styles.getPropertyValue('--' + name).trim();
}
