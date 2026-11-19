import { useEffect, useMemo, useState, type ReactNode } from 'react';
import { MantineProvider, localStorageColorSchemeManager } from '@mantine/core';
import { DatesProvider } from '@mantine/dates';
import { ModalsProvider } from '@mantine/modals';
import { Notifications } from '@mantine/notifications';
import { QueryClientProvider } from '@tanstack/react-query';
import { RouterProvider } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { queryClient } from './api/queryClient';
import type { Branding } from './api/types';
import { AuthProvider } from './auth/AuthProvider';
import { useAuth } from './auth/useAuth';
import { BrandingContext } from './branding/BrandingContext';
import { dayjsLocaleFor } from './i18n';
import { router } from './router';
import { getPalette } from './branding/palettes';
import {
  readSessionBrandingCache,
  resolveBranding,
  useBaseDocumentTitle,
  usePublicBranding,
  writeSessionBrandingCache,
} from './branding/appBranding';
import { BrandFavicon } from './branding/BrandFavicon';
import { createAppTheme, createCssVariablesResolver } from './theme';

const colorSchemeManager = localStorageColorSchemeManager({ key: 'olympus.color-scheme' });

function ThemedProviders({ children }: { children: ReactNode }) {
  const { me, status } = useAuth();
  const { t, i18n } = useTranslation('common');
  const [loginPreview, setLoginPreview] = useState<Branding | null>(null);
  const [sessionCache] = useState(readSessionBrandingCache);
  const defaultTenant = usePublicBranding('', !me);

  const sessionTenant = me?.tenant ?? null;
  useEffect(() => {
    if (sessionTenant) {
      writeSessionBrandingCache({
        appName: sessionTenant.appName,
        paletteId: sessionTenant.paletteId,
        iconId: sessionTenant.iconId,
      });
    }
    else if (status === 'anonymous') writeSessionBrandingCache(null);
  }, [sessionTenant, status]);

  const branding = resolveBranding({
    sessionTenant,
    sessionResuming: status === 'loading',
    sessionCache,
    loginPreview,
    defaultTenant: defaultTenant.data,
  });
  const { appName, paletteId, iconId } = branding;
  useBaseDocumentTitle(appName);

  const palette = getPalette(paletteId);
  const theme = useMemo(() => createAppTheme(palette), [palette]);
  const cssVariablesResolver = useMemo(() => createCssVariablesResolver(palette), [palette]);
  const context = useMemo(
    () => ({ branding: { appName, paletteId, iconId }, setLoginPreview }),
    [appName, paletteId, iconId],
  );

  return (
    <BrandingContext.Provider value={context}>
      <MantineProvider
        theme={theme}
        cssVariablesResolver={cssVariablesResolver}
        colorSchemeManager={colorSchemeManager}
        defaultColorScheme="auto"
      >
        <BrandFavicon />
        <DatesProvider settings={{ locale: dayjsLocaleFor(i18n.resolvedLanguage ?? 'en') }}>
          <ModalsProvider labels={{ confirm: t('actions.confirm'), cancel: t('actions.cancel') }}>
            <Notifications position="top-right" limit={5} />
            {children}
          </ModalsProvider>
        </DatesProvider>
      </MantineProvider>
    </BrandingContext.Provider>
  );
}

export function App() {
  return (
    <QueryClientProvider client={queryClient}>
      <AuthProvider>
        <ThemedProviders>
          <RouterProvider router={router} />
        </ThemedProviders>
      </AuthProvider>
    </QueryClientProvider>
  );
}
