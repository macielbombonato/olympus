import { describe, expect, it } from 'vitest';
import { PALETTES, PALETTE_IDS, buildScale, getPalette, isPaletteId, previewSurface } from './palettes';
import { createAppTheme, resolveTenantPrimary } from '../theme';

function channel(v: number): number {
  const c = v / 255;
  return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4;
}

function luminance(hex: string): number {
  const h = hex.replace('#', '');
  const [r, g, b] = [0, 2, 4].map((i) => channel(parseInt(h.slice(i, i + 2), 16)));
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}

function contrast(a: string, b: string): number {
  const [hi, lo] = [luminance(a), luminance(b)].sort((x, y) => y - x);
  return (hi + 0.05) / (lo + 0.05);
}

/** Best of white / near-black text, which is what Mantine's `autoContrast` picks for filled controls. */
const bestText = (bg: string) => Math.max(contrast(bg, '#ffffff'), contrast(bg, '#000000'));

describe('palettes', () => {
  it('declares the ids accepted by the backend, each exactly once', () => {
    expect(PALETTES.map((p) => p.id)).toEqual([...PALETTE_IDS]);
    expect(PALETTES.length).toBeGreaterThanOrEqual(4);
  });

  it('is accessible in both color schemes', () => {
    for (const p of PALETTES) {
      // filled primary controls: legible label in both schemes
      expect(bestText(p.light.primary), `${p.id} light primary`).toBeGreaterThanOrEqual(4.5);
      expect(bestText(p.dark.primary), `${p.id} dark primary`).toBeGreaterThanOrEqual(4.5);
      // light primary carries white text (used by the hero panel / logo)
      expect(contrast(p.light.primary, '#ffffff'), `${p.id} light primary on white`).toBeGreaterThanOrEqual(4.5);
      // dark primary must stand out against the dark page (links, outlines)
      expect(contrast(p.dark.primary, '#242424'), `${p.id} dark primary on dark`).toBeGreaterThanOrEqual(4.5);
    }
  });

  it('makes every palette visibly different from the others in both schemes', () => {
    for (const scheme of ['light', 'dark'] as const) {
      const primaries = PALETTES.map((p) => p[scheme].primary);
      expect(new Set(primaries).size).toBe(PALETTES.length);
    }
  });

  it('falls back to the first palette for unknown ids', () => {
    expect(getPalette('nope').id).toBe('olympus');
    expect(getPalette(undefined).id).toBe('olympus');
    expect(isPaletteId('forest')).toBe(true);
    expect(isPaletteId('nope')).toBe(false);
  });

  it('builds a 10-shade scale with the light color at 6 and the dark color at 5', () => {
    const scale = buildScale('#1971c2', '#4dabf7');
    expect(scale).toHaveLength(10);
    expect(scale[6]).toBe('#1971c2');
    expect(scale[5]).toBe('#4dabf7');
    expect(luminance(scale[0])).toBeGreaterThan(luminance(scale[9]));
  });

  it('resolves the body surface placeholder for previews', () => {
    expect(previewSurface('var(--mantine-color-body)', 'light')).toBe('#ffffff');
    expect(previewSurface('var(--mantine-color-body)', 'dark')).toBe('#242424');
    expect(previewSurface('#eaf5ec', 'dark')).toBe('#eaf5ec');
  });
});

describe('theme', () => {
  it('uses the palette as primary unless the tenant picked its own color', () => {
    expect(createAppTheme(getPalette('forest')).primaryColor).toBe('brand');
    expect(createAppTheme(getPalette('forest'), 'red').primaryColor).toBe('red');
    expect(resolveTenantPrimary('blue')).toBeNull();
    expect(resolveTenantPrimary('red')).toBe('red');
    expect(resolveTenantPrimary('not-a-color')).toBeNull();
    expect(resolveTenantPrimary(undefined)).toBeNull();
  });
});
