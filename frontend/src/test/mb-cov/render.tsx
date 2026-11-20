import { MantineProvider } from '@mantine/core';
import { DatesProvider } from '@mantine/dates';
import { ModalsProvider } from '@mantine/modals';
import { Notifications } from '@mantine/notifications';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, type RenderOptions } from '@testing-library/react';
import type { ReactElement, ReactNode } from 'react';
import { MemoryRouter } from 'react-router-dom';
import { vi } from 'vitest';
import type { Me } from '../../api/types';
import { AuthContext, type AuthContextValue } from '../../auth/AuthProvider';
import { BrandingContext } from '../../branding/BrandingContext';
import { makeMe } from './fixtures';

export function authValue(me: Me | null, patch: Partial<AuthContextValue> = {}): AuthContextValue {
  const granted = new Set(me?.permissions ?? []);
  return {
    status: me ? 'authenticated' : 'anonymous',
    me,
    login: vi.fn(async () => {
      if (!me) throw new Error('no user');
      return me;
    }),
    logout: vi.fn(async () => {}),
    applyTokenResponse: vi.fn(),
    reloadMe: vi.fn(async () => me),
    setMe: vi.fn(),
    hasPermission: (permission: string) => !!me && (me.root || granted.has(permission)),
    hasAny: (permissions: readonly string[]) => !!me && (me.root || permissions.some((p) => granted.has(p))),
    ...patch,
  };
}

export function makeQueryClient() {
  return new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  });
}

export function renderUi(
  ui: ReactElement,
  {
    me = makeMe(),
    route = '/',
    auth,
    client,
    withRouter = true,
  }: {
    me?: Me | null;
    route?: string;
    auth?: AuthContextValue;
    client?: QueryClient;
    withRouter?: boolean;
  } = {},
  options?: RenderOptions,
) {
  const queryClient = client ?? makeQueryClient();
  const value = auth ?? authValue(me);
  function Wrapper({ children }: { children: ReactNode }) {
    const routed = withRouter ? <MemoryRouter initialEntries={[route]}>{children}</MemoryRouter> : children;
    return (
      <QueryClientProvider client={queryClient}>
        <AuthContext.Provider value={value}>
          <BrandingContext.Provider
            value={{
              branding: { appName: 'Olympus', paletteId: 'olympus', iconId: 'olympus' },
              setLoginPreview: vi.fn(),
            }}
          >
            <MantineProvider defaultColorScheme="light" env="test">
              <DatesProvider settings={{ locale: 'en' }}>
                <ModalsProvider>
                  <Notifications />
                  {routed}
                </ModalsProvider>
              </DatesProvider>
            </MantineProvider>
          </BrandingContext.Provider>
        </AuthContext.Provider>
      </QueryClientProvider>
    );
  }
  return { ...render(ui, { wrapper: Wrapper, ...options }), queryClient, auth: value };
}
