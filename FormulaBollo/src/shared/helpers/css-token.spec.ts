import { readCssToken } from './css-token';

describe('readCssToken', () => {
  afterEach(() => document.documentElement.style.removeProperty('--test-token'));

  it('trims a root token and reads its current value on every call', () => {
    document.documentElement.style.setProperty('--test-token', '  #123456  ');
    expect(readCssToken('test-token')).toBe('#123456');
    document.documentElement.style.setProperty('--test-token', '#abcdef');
    expect(readCssToken('test-token')).toBe('#abcdef');
  });

  it('accepts a computed declaration for scoped tokens and returns empty for missing tokens', () => {
    const element = document.createElement('div');
    element.style.setProperty('--test-token', '  local  ');
    document.body.append(element);
    try {
      expect(readCssToken('test-token', getComputedStyle(element))).toBe('local');
      expect(readCssToken('missing-test-token')).toBe('');
    } finally { element.remove(); }
  });
});
