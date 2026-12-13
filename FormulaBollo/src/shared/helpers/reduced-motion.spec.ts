import { prefersReducedMotion } from './reduced-motion';

describe('prefersReducedMotion', () => {
  it('reads the current preference each time', () => {
    const media = spyOn(window, 'matchMedia').and.returnValues(
      { matches: false } as MediaQueryList,
      { matches: true } as MediaQueryList
    );
    expect(prefersReducedMotion()).toBeFalse();
    expect(prefersReducedMotion()).toBeTrue();
    expect(media).toHaveBeenCalledWith('(prefers-reduced-motion: reduce)');
  });
});
