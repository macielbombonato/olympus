import { useEffect } from 'react';
import { useComputedColorScheme } from '@mantine/core';
import { useAppBranding } from './appBranding';
import { applyFavicon, faviconDataUrl } from './favicon';
import { getPalette } from './palettes';

/** Keeps the browser-tab icon in sync with the tenant mark and the active color scheme. */
export function BrandFavicon() {
  const { iconId, paletteId } = useAppBranding();
  const scheme = useComputedColorScheme('light', { getInitialValueInEffect: true });
  const primary = getPalette(paletteId)[scheme].primary;

  useEffect(() => {
    applyFavicon(faviconDataUrl(iconId, primary));
  }, [iconId, primary]);

  return null;
}
