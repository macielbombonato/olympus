import { createContext, useContext } from 'react';

export interface BrandingContextValue {
  /** Sets the primary color shown before login (from `/auth/tenants/public/{key}`); null resets. */
  setLoginTheme: (theme: string | null) => void;
}

export const BrandingContext = createContext<BrandingContextValue>({ setLoginTheme: () => undefined });

export function useBranding() {
  return useContext(BrandingContext);
}
