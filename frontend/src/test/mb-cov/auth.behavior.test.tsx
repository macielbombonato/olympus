// @vitest-environment jsdom
import { MantineProvider } from '@mantine/core';
import { Notifications } from '@mantine/notifications';
import { QueryClientProvider } from '@tanstack/react-query';
import { render, renderHook, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import type { ReactNode } from 'react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { authApi } from '../../api/auth';
import { onTokensRefreshed, refreshSession, setSessionExpiredHandler } from '../../api/client';
import type { Me, TokenResponse } from '../../api/types';
import { AuthContext, AuthProvider } from '../../auth/AuthProvider';
import { RedirectIfAuthenticated, RequireAuth, RequirePermission } from '../../auth/guards';
import { useAuth, useMe } from '../../auth/useAuth';
import { tokenStore } from '../../auth/tokenStore';
import { P } from '../../auth/permissions';
import { jwtPart, makeMe } from './fixtures';
import { authValue, makeQueryClient, renderUi } from './render';

vi.mock('../../api/auth', async () => {
  const mocked = await import('./apiMock');
  return {
    authApi: mocked.authApi,
    usersApi: mocked.usersApi,
    groupsApi: mocked.groupsApi,
    tenantsApi: mocked.tenantsApi,
  };
});

vi.mock('../../api/client', async () => {
  const actual = await vi.importActual<typeof import('../../api/client')>('../../api/client');
  return {
    ...actual,
    refreshSession: vi.fn(),
    onTokensRefreshed: vi.fn((listener: (tr: TokenResponse) => void) => actual.onTokensRefreshed(listener)),
    setSessionExpiredHandler: vi.fn((handler: (() => void) | null) => actual.setSessionExpiredHandler(handler)),
  };
});

function accessToken(seconds = 3600) {
  return `${jwtPart({ alg: 'none' })}.${jwtPart({ exp: Math.floor(Date.now() / 1000) + seconds, sub: 'user-1' })}.sig`;
}

function session(seconds = 3600, user = makeMe()): TokenResponse {
  return { accessToken: accessToken(seconds), refreshToken: 'refresh-next', tokenType: 'Bearer', expiresIn: seconds, user };
}

function Probe() {
  const auth = useAuth();
  return (
    <div>
      <span data-testid="status">{auth.status}</span>
      <span data-testid="name">{auth.me?.name ?? ''}</span>
      <span data-testid="can">{String(auth.hasPermission(P.USER_LIST))}</span>
      <button type="button" onClick={() => void auth.login({ username: 'ada', password: 'secret' })}>
        do-login
      </button>
      <button type="button" onClick={() => void auth.logout()}>
        do-logout
      </button>
      <button type="button" onClick={() => void auth.reloadMe()}>
        do-reload
      </button>
    </div>
  );
}

function mount(ui: ReactNode = <Probe />) {
  return render(
    <QueryClientProvider client={makeQueryClient()}>
      <MantineProvider env="test">
        <Notifications />
        <AuthProvider>{ui}</AuthProvider>
      </MantineProvider>
    </QueryClientProvider>,
  );
}

describe('AuthProvider', () => {
  beforeEach(() => {
    localStorage.clear();
    tokenStore.clear();
    vi.mocked(refreshSession).mockReset();
    vi.mocked(authApi.login).mockReset();
    vi.mocked(authApi.logout).mockReset();
    vi.mocked(authApi.me).mockReset();
    vi.mocked(onTokensRefreshed).mockClear();
    vi.mocked(setSessionExpiredHandler).mockClear();
  });

  it('stays anonymous when there is no refresh token', async () => {
    mount();
    expect(screen.getByTestId('status')).toHaveTextContent('anonymous');
    expect(refreshSession).not.toHaveBeenCalled();
  });

  it('resumes a session, reloads the profile, and ignores a cancelled bootstrap', async () => {
    localStorage.setItem(tokenStore.storageKey, 'stored-refresh');
    let resolveRefresh: (value: TokenResponse) => void = () => {};
    vi.mocked(refreshSession).mockReturnValue(new Promise((resolve) => { resolveRefresh = resolve; }));
    vi.mocked(authApi.me).mockResolvedValue(makeMe({ name: 'Reloaded Ada' }));
    const view = mount();
    expect(screen.getByTestId('status')).toHaveTextContent('loading');
    view.unmount();
    resolveRefresh(session());

    vi.mocked(refreshSession).mockResolvedValue(session());
    mount();
    await waitFor(() => expect(screen.getByTestId('name')).toHaveTextContent('Reloaded Ada'));
    expect(screen.getByTestId('status')).toHaveTextContent('authenticated');
  });

  it('drops a session that cannot be resumed', async () => {
    localStorage.setItem(tokenStore.storageKey, 'stored-refresh');
    vi.mocked(refreshSession).mockRejectedValue(new Error('revoked'));
    mount();
    await waitFor(() => expect(screen.getByTestId('status')).toHaveTextContent('anonymous'));
  });

  it('logs in, applies a rotated user, reloads, and logs out even if the server call fails', async () => {
    const user = userEvent.setup();
    vi.mocked(authApi.login).mockResolvedValue(session(3600, makeMe({ locale: 'pt-BR', name: 'Ada' })));
    vi.mocked(authApi.me).mockResolvedValueOnce(makeMe({ name: 'From server' })).mockRejectedValueOnce(new Error('down'));
    vi.mocked(authApi.logout).mockRejectedValue(new Error('offline'));
    mount();
    await user.click(screen.getByRole('button', { name: 'do-login' }));
    await waitFor(() => expect(screen.getByTestId('name')).toHaveTextContent('Ada'));
    expect(document.documentElement.lang).toBe('pt-BR');

    const listener = vi.mocked(onTokensRefreshed).mock.calls.at(-1)?.[0];
    listener?.({ ...session(), user: makeMe({ name: 'Rotated' }) });
    await waitFor(() => expect(screen.getByTestId('name')).toHaveTextContent('Rotated'));

    await user.click(screen.getByRole('button', { name: 'do-reload' }));
    await waitFor(() => expect(screen.getByTestId('name')).toHaveTextContent('From server'));
    await user.click(screen.getByRole('button', { name: 'do-reload' }));
    await user.click(screen.getByRole('button', { name: 'do-logout' }));
    await waitFor(() => expect(screen.getByTestId('status')).toHaveTextContent('anonymous'));
    expect(authApi.logout).toHaveBeenCalled();
  });

  it('shows a session-expired notice and ends the session from another tab', async () => {
    const user = userEvent.setup();
    vi.mocked(authApi.login).mockResolvedValue(session());
    mount();
    await user.click(screen.getByRole('button', { name: 'do-login' }));
    await screen.findByText('Ada Lovelace');
    const handler = vi.mocked(setSessionExpiredHandler).mock.calls.at(-1)?.[0];
    handler?.();
    expect(await screen.findByText('Session expired')).toBeInTheDocument();
    expect(screen.getByTestId('status')).toHaveTextContent('anonymous');

    vi.mocked(authApi.login).mockResolvedValue(session());
    await user.click(screen.getByRole('button', { name: 'do-login' }));
    await screen.findByText('Ada Lovelace');
    window.dispatchEvent(new StorageEvent('storage', { key: tokenStore.storageKey, newValue: null }));
    await waitFor(() => expect(screen.getByTestId('status')).toHaveTextContent('anonymous'));
  });

  it('refreshes before expiry and when the tab becomes visible with a stale token', async () => {
    vi.useFakeTimers();
    vi.mocked(authApi.login).mockResolvedValue(session(70));
    vi.mocked(refreshSession).mockResolvedValue(session(70));
    mount();
    await vi.advanceTimersByTimeAsync(0);
    screen.getByRole('button', { name: 'do-login' }).click();
    await vi.advanceTimersByTimeAsync(20);
    expect(refreshSession).not.toHaveBeenCalled();
    await vi.advanceTimersByTimeAsync(11_000);
    expect(refreshSession).toHaveBeenCalled();

    vi.mocked(refreshSession).mockRejectedValue(new Error('expired'));
    Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => 'visible' });
    document.dispatchEvent(new Event('visibilitychange'));
    await vi.advanceTimersByTimeAsync(0);
    vi.useRealTimers();
  });
});

describe('auth hooks and guards', () => {
  it('requires a provider and an authenticated user', () => {
    expect(() => renderHook(() => useAuth())).toThrow(/AuthProvider/);
    expect(() =>
      renderHook(() => useMe(), {
        wrapper: ({ children }) => <AuthContextProbe me={null}>{children}</AuthContextProbe>,
      }),
    ).toThrow(/authenticated/);
    const { result } = renderHook(() => useMe(), {
      wrapper: ({ children }) => <AuthContextProbe me={makeMe()}>{children}</AuthContextProbe>,
    });
    expect(result.current.me.username).toBe('ada');
  });

  it('gates routes on authentication and permission', () => {
    renderUi(
      <Routes>
        <Route element={<RequireAuth />}>
          <Route path="/" element={<div>private outlet</div>} />
        </Route>
        <Route path="/login" element={<div>login screen</div>} />
      </Routes>,
      { auth: authValue(null, { status: 'loading' }), route: '/' },
    );
    expect(screen.getByRole('status')).toBeInTheDocument();

    const anonymous = renderUi(
      <Routes>
        <Route path="/" element={<RequireAuth><div>private</div></RequireAuth>} />
        <Route path="/login" element={<div>login screen</div>} />
      </Routes>,
      { me: null, route: '/' },
    );
    expect(anonymous.getByText('login screen')).toBeInTheDocument();

    renderUi(<RequireAuth><div>private</div></RequireAuth>, { route: '/app' });
    expect(screen.getByText('private')).toBeInTheDocument();

    renderUi(<RequirePermission perm={P.AUDIT_LIST}><div>audit</div></RequirePermission>, {
      me: makeMe({ permissions: [] }),
    });
    expect(screen.getByText('Access denied')).toBeInTheDocument();

    renderUi(
      <RequirePermission perm={P.USER_LIST} anyOf={[P.GROUP_LIST]}>
        <div>allowed</div>
      </RequirePermission>,
      { me: makeMe({ root: true, permissions: [] }) },
    );
    expect(screen.getByText('allowed')).toBeInTheDocument();

    renderUi(<RequirePermission anyOf={[P.GROUP_LIST]}><div>nope</div></RequirePermission>, {
      me: makeMe({ permissions: [P.USER_LIST] }),
    });
    expect(screen.getAllByText('Access denied').length).toBeGreaterThan(0);

    const redirect = render(
      <MantineProvider env="test">
        <AuthContextProbe me={makeMe()}>
          <MemoryRouter initialEntries={[{ pathname: '/login', state: { from: '/users' } }]}>
            <Routes>
              <Route path="/login" element={<RedirectIfAuthenticated><div>form</div></RedirectIfAuthenticated>} />
              <Route path="/users" element={<div>users dest</div>} />
              <Route path="/" element={<div>home dest</div>} />
            </Routes>
          </MemoryRouter>
        </AuthContextProbe>
      </MantineProvider>,
    );
    expect(redirect.getByText('users dest')).toBeInTheDocument();

    render(
      <MantineProvider env="test">
        <AuthContextProbe me={makeMe()}>
          <MemoryRouter initialEntries={[{ pathname: '/login', state: { from: '/login' } }]}>
            <Routes>
              <Route path="/login" element={<RedirectIfAuthenticated><div>form</div></RedirectIfAuthenticated>} />
              <Route path="/" element={<div>home dest</div>} />
            </Routes>
          </MemoryRouter>
        </AuthContextProbe>
      </MantineProvider>,
    );
    expect(screen.getByText('home dest')).toBeInTheDocument();

    renderUi(<RedirectIfAuthenticated><div>form</div></RedirectIfAuthenticated>, {
      auth: authValue(null, { status: 'loading' }),
    });
    expect(screen.getAllByRole('status').length).toBeGreaterThan(0);
    renderUi(<RedirectIfAuthenticated><div>the form</div></RedirectIfAuthenticated>, { me: null });
    expect(screen.getByText('the form')).toBeInTheDocument();
  });
});

function AuthContextProbe({ me, children }: { me: Me | null; children: ReactNode }) {
  return <AuthContext.Provider value={authValue(me)}>{children}</AuthContext.Provider>;
}
