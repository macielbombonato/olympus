import { describe, expect, it } from 'vitest';
import { formatTitle } from './title';
import { sanitizeBranding } from './usePlatformBranding';

describe('formatTitle', () => {
  it('suffixes the application name on inner pages', () => {
    expect(formatTitle('Modules', 'Acme')).toBe('Modules · Acme');
  });

  it('is just the application name without a page title', () => {
    expect(formatTitle(null, 'Acme')).toBe('Acme');
    expect(formatTitle('  ', 'Acme')).toBe('Acme');
    expect(formatTitle(undefined, 'Acme')).toBe('Acme');
  });
});

describe('sanitizeBranding', () => {
  it('falls back to Olympus / olympus for missing or invalid data', () => {
    expect(sanitizeBranding(null)).toEqual({ appName: 'Olympus', paletteId: 'olympus' });
    expect(sanitizeBranding({ appName: '   ', paletteId: 'neon' })).toEqual({ appName: 'Olympus', paletteId: 'olympus' });
  });

  it('keeps valid values, trimmed and capped at 40 characters', () => {
    expect(sanitizeBranding({ appName: '  Acme  ', paletteId: 'sunset' })).toEqual({ appName: 'Acme', paletteId: 'sunset' });
    expect(sanitizeBranding({ appName: 'x'.repeat(60), paletteId: 'slate' }).appName).toHaveLength(40);
  });
});
