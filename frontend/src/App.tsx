import { useMemo, useState, type ReactNode } from 'react';
import { MantineProvider, localStorageColorSchemeManager } from '@mantine/core';
import { DatesProvider } from '@mantine/dates';
import { ModalsProvider } from '@mantine/modals';
import { Notifications } from '@mantine/notifications';
import { QueryClientProvider } from '@tanstack/react-query';
import { RouterProvider } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { queryClient } from './api/queryClient';
import { AuthProvider } from './auth/AuthProvider';
import { useAuth } from './auth/useAuth';
import { BrandingContext } from './components/branding';
import { dayjsLocaleFor } from './i18n';
import { router } from './router';
import { getPalette } from './branding/palettes';
import { useBaseDocumentTitle, usePlatformBranding } from './branding/usePlatformBranding';
import { createAppTheme, createCssVariablesResolver, resolveTenantPrimary } from './theme';

const colorSchemeManager = localStorageColorSchemeManager({ key: 'olympus.color-scheme' });

function ThemedProviders({ children }: { children: ReactNode }) {
  const { me } = useAuth();
  const { t, i18n } = useTranslation('common');
  // Login page can preview a tenant's branding before authentication.
  const [loginTheme, setLoginTheme] = useState<string | null>(null);
  const { paletteId } = usePlatformBranding();
  useBaseDocumentTitle();
  const palette = getPalette(paletteId);
  const tenantPrimary = resolveTenantPrimary(me?.tenant.theme ?? loginTheme);
  const theme = useMemo(() => createAppTheme(palette, tenantPrimary), [palette, tenantPrimary]);
  const cssVariablesResolver = useMemo(() => createCssVariablesResolver(palette), [palette]);
  const branding = useMemo(() => ({ setLoginTheme }), []);

  return (
    <BrandingContext.Provider value={branding}>
      <MantineProvider
        theme={theme}
        cssVariablesResolver={cssVariablesResolver}
        colorSchemeManager={colorSchemeManager}
        defaultColorScheme="auto"
      >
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
