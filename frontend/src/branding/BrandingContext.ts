import { createContext, useContext } from 'react';
import type { Branding } from '../api/types';
import { DEFAULT_ICON_ID } from './icons';
import { DEFAULT_APP_NAME, DEFAULT_PALETTE_ID } from './palettes';

export interface BrandingContextValue {
  /** Branding currently applied to the shell (signed-in tenant, login preview or default tenant). */
  branding: Branding;
  /** Login page: branding of the tenant key typed by the user; null falls back to the default tenant. */
  setLoginPreview: (branding: Branding | null) => void;
}

export const BrandingContext = createContext<BrandingContextValue>({
  branding: { appName: DEFAULT_APP_NAME, paletteId: DEFAULT_PALETTE_ID, iconId: DEFAULT_ICON_ID },
  setLoginPreview: () => undefined,
});

export function useBrandingContext() {
  return useContext(BrandingContext);
}
