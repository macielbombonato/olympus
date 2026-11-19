import type { MantineColorsTuple } from '@mantine/core';

/** Tokens of one palette in one color scheme. Colors are `#rrggbb`, except the surfaces which may be any CSS color. */
export interface SchemeColors {
  /** Primary brand color (filled buttons, links, focus rings). */
  primary: string;
  /** Secondary / accent color (logo gradient, hero panel, highlights). */
  accent: string;
  /** Background of the top header. */
  header: string;
  /** Background of the side navigation. */
  navbar: string;
}

export interface Palette {
  /** Persisted id (must match the ids accepted by auth-service `TenantBranding`). */
  id: PaletteId;
  light: SchemeColors;
  dark: SchemeColors;
}

export const PALETTE_IDS = ['olympus', 'forest', 'sunset', 'slate', 'ocean', 'amber', 'violet', 'crimson'] as const;
export type PaletteId = (typeof PALETTE_IDS)[number];

export const DEFAULT_PALETTE_ID: PaletteId = 'olympus';
export const DEFAULT_APP_NAME = 'Olympus';
export const MAX_APP_NAME_LENGTH = 40;

/**
 * Light primaries are dark enough for white text (>= 4.5:1); dark primaries are lighter, so they stand out on dark
 * surfaces and Mantine's `autoContrast` gives them dark text. Hexes are checked by `palettes.test.ts`.
 */
export const PALETTES: readonly Palette[] = [
  {
    id: 'olympus',
    light: { primary: '#1971c2', accent: '#9c36b5', header: 'var(--mantine-color-body)', navbar: 'var(--mantine-color-body)' },
    dark: { primary: '#4dabf7', accent: '#da77f2', header: 'var(--mantine-color-body)', navbar: 'var(--mantine-color-body)' },
  },
  {
    id: 'forest',
    light: { primary: '#237a36', accent: '#0b7285', header: '#eaf5ec', navbar: '#f3faf4' },
    dark: { primary: '#69db7c', accent: '#3bc9db', header: '#13261a', navbar: '#0f1d15' },
  },
  {
    id: 'sunset',
    light: { primary: '#c2410c', accent: '#c2255c', header: '#fff1e6', navbar: '#fff8f1' },
    dark: { primary: '#ff922b', accent: '#f783ac', header: '#2e1a10', navbar: '#25150d' },
  },
  {
    id: 'slate',
    light: { primary: '#3d5a80', accent: '#0c8599', header: '#e9edf2', navbar: '#f3f5f8' },
    dark: { primary: '#8fb0d9', accent: '#66d9e8', header: '#1a2029', navbar: '#141a22' },
  },
  {
    id: 'ocean',
    light: { primary: '#0b7285', accent: '#364fc7', header: '#e3f6f8', navbar: '#f2fbfc' },
    dark: { primary: '#3bc9db', accent: '#91a7ff', header: '#102428', navbar: '#0c1c1e' },
  },
  {
    id: 'amber',
    light: { primary: '#ad4e00', accent: '#862e9c', header: '#fff4e0', navbar: '#fffaf2' },
    dark: { primary: '#fcc419', accent: '#e599f7', header: '#2a1e0c', navbar: '#21180a' },
  },
  {
    id: 'violet',
    light: { primary: '#6741d9', accent: '#087f5b', header: '#f3eefe', navbar: '#f8f5ff' },
    dark: { primary: '#b197fc', accent: '#63e6be', header: '#1b1428', navbar: '#15101f' },
  },
  {
    id: 'crimson',
    light: { primary: '#b42318', accent: '#ad4e00', header: '#fdecea', navbar: '#fff6f5' },
    dark: { primary: '#ff6b6b', accent: '#fcc419', header: '#2a1212', navbar: '#210e0e' },
  },
];

export function isPaletteId(value: unknown): value is PaletteId {
  return typeof value === 'string' && (PALETTE_IDS as readonly string[]).includes(value);
}

export function getPalette(id: string | null | undefined): Palette {
  return PALETTES.find((p) => p.id === id) ?? PALETTES[0];
}

type Rgb = [number, number, number];

function parseHex(hex: string): Rgb {
  const h = hex.replace('#', '');
  return [parseInt(h.slice(0, 2), 16), parseInt(h.slice(2, 4), 16), parseInt(h.slice(4, 6), 16)];
}

function toHex([r, g, b]: Rgb): string {
  return `#${[r, g, b].map((v) => Math.round(v).toString(16).padStart(2, '0')).join('')}`;
}

function mix(from: string, to: string, amount: number): string {
  const a = parseHex(from);
  const b = parseHex(to);
  return toHex([0, 1, 2].map((i) => a[i] + (b[i] - a[i]) * amount) as Rgb);
}

/**
 * Builds a Mantine 10-shade scale where shade 6 is the light-scheme color and shade 5 the dark-scheme color
 * (the theme uses `primaryShade: { light: 6, dark: 5 }`). Shades 0-4 are tints, 7-9 progressively darker.
 */
export function buildScale(light: string, dark: string): MantineColorsTuple {
  return [
    mix(dark, '#ffffff', 0.9),
    mix(dark, '#ffffff', 0.78),
    mix(dark, '#ffffff', 0.62),
    mix(dark, '#ffffff', 0.42),
    mix(dark, '#ffffff', 0.2),
    dark,
    light,
    mix(light, '#000000', 0.14),
    mix(light, '#000000', 0.28),
    mix(light, '#000000', 0.42),
  ];
}

/** Solid color of a surface token for static previews (resolves the `--mantine-color-body` placeholder). */
export function previewSurface(color: string, scheme: 'light' | 'dark'): string {
  return color.startsWith('var(') ? (scheme === 'dark' ? '#242424' : '#ffffff') : color;
}
