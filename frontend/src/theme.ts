import { createTheme, type MantineColor } from '@mantine/core';
import { TENANT_THEMES } from './api/types';

export const DEFAULT_PRIMARY: MantineColor = 'indigo';

export function resolvePrimaryColor(theme: string | null | undefined): MantineColor {
  return theme && (TENANT_THEMES as readonly string[]).includes(theme) ? theme : DEFAULT_PRIMARY;
}

export function createAppTheme(primaryColor: MantineColor) {
  return createTheme({
    primaryColor,
    primaryShade: { light: 6, dark: 5 },
    defaultRadius: 'md',
    cursorType: 'pointer',
    fontFamily:
      'Inter, ui-sans-serif, system-ui, -apple-system, "Segoe UI", Roboto, "Helvetica Neue", Arial, sans-serif',
    headings: { fontWeight: '650' },
    components: {
      Card: { defaultProps: { withBorder: true, radius: 'lg' } },
      Paper: { defaultProps: { radius: 'lg' } },
      Tooltip: { defaultProps: { withArrow: true, openDelay: 300 } },
      Badge: { defaultProps: { radius: 'sm' } },
      Modal: { defaultProps: { radius: 'lg', centered: true } },
      Drawer: { defaultProps: { position: 'right' } },
    },
  });
}
