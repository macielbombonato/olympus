// @vitest-environment jsdom
import { screen, waitFor } from '@testing-library/react';
import { StrictMode } from 'react';
import { useLocation } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { makeMe } from '../../test/mb-cov/fixtures';
import { authValue, renderUi } from '../../test/mb-cov/render';
import { LoginPage } from './LoginPage';

const sso = vi.hoisted(() => ({ publicProviders: vi.fn(), session: vi.fn() }));
vi.mock('../../api/sso', () => ({ ssoApi: sso }));
vi.mock('../../api/auth', () => ({
  authApi: { publicBranding: vi.fn(async () => ({ appName: 'Acme', paletteId: 'olympus', iconId: 'olympus' })) },
}));

function Search() {
  return <output data-testid="search">{useLocation().search}</output>;
}

function renderLogin(route: string) {
  const auth = authValue(null);
  renderUi(
    <StrictMode>
      <LoginPage />
      <Search />
    </StrictMode>,
    { me: null, route, auth },
  );
  return auth;
}

describe('SSO on the login page', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    sso.publicProviders.mockResolvedValue([]);
  });

  it('links each enabled provider to its start URL', async () => {
    sso.publicProviders.mockResolvedValue([
      { key: 'google', displayName: 'Google', startUrl: '/api/auth/sso/google/start?tenant=acme' },
    ]);
    renderLogin('/login?tenant=acme');
    const link = await screen.findByRole('link', { name: 'Sign in with Google' });
    expect(link).toHaveAttribute('href', '/api/auth/sso/google/start?tenant=acme');
    await waitFor(() => expect(sso.publicProviders).toHaveBeenCalledWith('acme'));
  });

  it('exchanges the ticket exactly once and applies the session', async () => {
    const tokens = { accessToken: 'a', refreshToken: 'r', tokenType: 'Bearer', expiresIn: 60, user: makeMe({ locale: 'en' }) };
    sso.session.mockResolvedValue(tokens);
    const auth = renderLogin('/login?sso=complete');
    await waitFor(() => expect(auth.applyTokenResponse).toHaveBeenCalledWith(tokens));
    expect(sso.session).toHaveBeenCalledTimes(1);
    expect(screen.getByTestId('search')).toHaveTextContent(/^$/);
    expect(sso.publicProviders).toHaveBeenCalledWith(undefined);
  });

  it('reports a failed ticket exchange', async () => {
    sso.session.mockRejectedValue(new Error('401'));
    renderLogin('/login?sso=complete');
    expect(await screen.findByRole('alert')).toHaveTextContent('Could not complete single sign-on');
  });

  it('translates the error code from the callback and clears it from the URL', async () => {
    renderLogin('/login?sso_error=email_not_verified&tenant=acme');
    expect(await screen.findByRole('alert')).toHaveTextContent('Your e-mail is not verified');
    await waitFor(() => expect(screen.getByTestId('search')).toHaveTextContent('?tenant=acme'));
    expect(sso.session).not.toHaveBeenCalled();
  });
});
