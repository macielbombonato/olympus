import { createTheme, type CSSVariablesResolver, type MantineColor } from '@mantine/core';
import { TENANT_THEMES } from './api/types';
import { buildScale, type Palette } from './branding/palettes';

/** Mantine color registered from the active palette (primary). */
export const BRAND_COLOR = 'brand';
/** Mantine color registered from the active palette (secondary / accent). */
export const ACCENT_COLOR = 'accent';

/** Tenant theme assigned by default (auth-service seeds it); it means "no tenant override". */
export const TENANT_DEFAULT_THEME = 'blue';

/**
 * A tenant that picked a color other than the default keeps recoloring the primary of the shell; the default
 * tenant theme defers to the platform palette, so changing the palette is visible out of the box.
 */
export function resolveTenantPrimary(theme: string | null | undefined): MantineColor | null {
  return theme && theme !== TENANT_DEFAULT_THEME && (TENANT_THEMES as readonly string[]).includes(theme) ? theme : null;
}

export function createAppTheme(palette: Palette, tenantPrimary: MantineColor | null = null) {
  return createTheme({
    colors: {
      [BRAND_COLOR]: buildScale(palette.light.primary, palette.dark.primary),
      [ACCENT_COLOR]: buildScale(palette.light.accent, palette.dark.accent),
    },
    primaryColor: tenantPrimary ?? BRAND_COLOR,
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
