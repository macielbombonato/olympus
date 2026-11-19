import { createTheme, type CSSVariablesResolver } from '@mantine/core';
import { buildScale, type Palette } from './branding/palettes';

/** Mantine color registered from the active palette (primary). */
export const BRAND_COLOR = 'brand';
/** Mantine color registered from the active palette (secondary / accent). */
export const ACCENT_COLOR = 'accent';

/** The tenant's palette is the only color source: primary and accent always come from it. */
export function createAppTheme(palette: Palette) {
  return createTheme({
    colors: {
      [BRAND_COLOR]: buildScale(palette.light.primary, palette.dark.primary),
      [ACCENT_COLOR]: buildScale(palette.light.accent, palette.dark.accent),
    },
    primaryColor: BRAND_COLOR,
    primaryShade: { light: 6, dark: 5 },
    autoContrast: true,
    defaultRadius: 'md',
    cursorType: 'pointer',
    fontFamily:
      'Inter, ui-sans-serif, system-ui, -apple-system, "Segoe UI", Roboto, "Helvetica Neue", Arial, sans-serif',
    headings: { fontWeight: '650' },
    components: {
      AppShell: {
        styles: {
          header: { background: 'var(--olympus-header-bg)' },
          navbar: { background: 'var(--olympus-navbar-bg)' },
        },
      },
      Card: { defaultProps: { withBorder: true, radius: 'lg' } },
      Paper: { defaultProps: { radius: 'lg' } },
      Tooltip: { defaultProps: { withArrow: true, openDelay: 300 } },
      Badge: { defaultProps: { radius: 'sm' } },
      Modal: { defaultProps: { radius: 'lg', centered: true } },
      Drawer: { defaultProps: { position: 'right' } },
    },
  });
}

/** Scheme-aware surface and accent tokens (`--olympus-*`) of the palette. */
export function createCssVariablesResolver(palette: Palette): CSSVariablesResolver {
  const tokens = (c: Palette['light']) => ({
    '--olympus-header-bg': c.header,
    '--olympus-navbar-bg': c.navbar,
    '--olympus-accent': c.accent,
  });
  return () => ({ variables: {}, light: tokens(palette.light), dark: tokens(palette.dark) });
}
