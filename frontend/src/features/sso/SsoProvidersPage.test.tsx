// @vitest-environment jsdom
import userEvent from '@testing-library/user-event';
import { screen, waitFor, within } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { SsoProvider } from '../../api/types';
import { P } from '../../auth/permissions';
import { makeAccessibleTenant, makeMe } from '../../test/mb-cov/fixtures';
import { renderUi } from '../../test/mb-cov/render';
import { SsoProvidersPage } from './SsoProvidersPage';

const sso = vi.hoisted(() => ({ list: vi.fn(), create: vi.fn(), update: vi.fn(), remove: vi.fn() }));
vi.mock('../../api/sso', () => ({ ssoApi: sso }));
vi.mock('../../api/auth', () => ({ authApi: { myTenants: vi.fn(async () => [makeAccessibleTenant()]) } }));

function provider(partial: Partial<SsoProvider> = {}): SsoProvider {
  return {
    id: 'p-okta',
    key: 'okta',
    type: 'OIDC',
    displayName: 'Okta',
    issuerUri: 'https://acme.okta.com',
    clientId: 'cid',
    clientSecretSet: true,
    scopes: 'openid email profile',
    enabled: true,
    global: false,
    tenantId: 'ten-1',
    tenantKey: 'acme',
    tenantName: 'Acme',
    allowedHostedDomain: null,
    redirectUri: 'https://olympus.test/api/auth/sso/okta/callback',
    editable: true,
    createdAt: null,
    updatedAt: null,
    ...partial,
  };
}

const google = provider({
  id: 'p-google',
  key: 'google',
  displayName: 'Google',
  global: true,
  tenantId: null,
  tenantKey: null,
  tenantName: null,
  editable: false,
  enabled: false,
});

/** Tenant-level administrator: SSO_MANAGE without SSO_GLOBAL_MANAGE. */
const tenantAdmin = makeMe({ permissions: Object.values(P).filter((p) => p !== P.SSO_GLOBAL_MANAGE) });

describe('SSO providers administration', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    sso.list.mockResolvedValue([provider(), google]);
  });

  it('lists providers alphabetically with the help closed and globals read-only', async () => {
    renderUi(<SsoProvidersPage />, { me: tenantAdmin });
    await screen.findByText('Okta');
    const names = screen.getAllByRole('row').slice(1).map((r) => within(r).getAllByRole('cell')[0].textContent);
    expect(names).toEqual([expect.stringContaining('Google'), expect.stringContaining('Okta')]);
    expect(screen.getByRole('button', { name: 'How to configure' })).toHaveAttribute('aria-expanded', 'false');
    expect(screen.getByText('Global')).toBeInTheDocument();
    expect(screen.getByText('Disabled')).toBeInTheDocument();
  });

  it('creates a tenant provider; the global switch needs SSO_GLOBAL_MANAGE', async () => {
    const user = userEvent.setup();
    sso.create.mockResolvedValue(provider({ id: 'p-sf', displayName: 'Salesforce' }));
    renderUi(<SsoProvidersPage />, { me: tenantAdmin });
    await user.click(await screen.findByRole('button', { name: 'New provider' }));
    const dialog = await screen.findByRole('dialog');
    expect(within(dialog).getByRole('switch', { name: /Global provider/ })).toBeDisabled();
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));
    expect(await within(dialog).findByText(/Use letters, digits and hyphens/)).toBeInTheDocument();
    await user.type(within(dialog).getByLabelText(/^Key/), 'salesforce');
    await user.type(within(dialog).getByLabelText(/^Button label/), 'Salesforce');
    await user.type(within(dialog).getByLabelText(/^Issuer URL/), 'https://login.salesforce.com');
    await user.type(within(dialog).getByLabelText(/^Client ID/), 'cid-sf');
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));
    await waitFor(() =>
      expect(sso.create).toHaveBeenCalledWith(
        expect.objectContaining({ key: 'salesforce', global: false, tenantId: 'ten-1', clientSecret: '', allowedHostedDomain: null }),
      ),
    );
  });

  it('edits keeping the stored secret and shows the redirect URI', async () => {
    const user = userEvent.setup();
    sso.update.mockResolvedValue(provider());
    renderUi(<SsoProvidersPage />, { me: makeMe() });
    await user.click(await screen.findByText('Okta'));
    const dialog = await screen.findByRole('dialog');
    expect(within(dialog).getByText(/A secret is stored/)).toBeInTheDocument();
    expect(within(dialog).getByDisplayValue('https://olympus.test/api/auth/sso/okta/callback')).toHaveAttribute('readonly');
    expect(within(dialog).getByRole('button', { name: 'Copy redirect URI' })).toBeInTheDocument();
    expect(within(dialog).getByRole('switch', { name: /Global provider/ })).toBeEnabled();
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(sso.update).toHaveBeenCalledWith('p-okta', expect.objectContaining({ clientSecret: '' })));
  });

  it('opens a global provider read-only for a tenant administrator and deletes editable ones', async () => {
    const user = userEvent.setup();
    sso.remove.mockResolvedValue(undefined);
    renderUi(<SsoProvidersPage />, { me: tenantAdmin });
    await user.click(await screen.findByText('Google'));
    const dialog = await screen.findByRole('dialog');
    expect(within(dialog).getByText(/editing requires SSO_GLOBAL_MANAGE/)).toBeInTheDocument();
    expect(within(dialog).queryByRole('button', { name: 'Save' })).not.toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: 'Close' }));

    await user.click(screen.getByRole('button', { name: 'More actions for Okta' }));
    await user.click(await screen.findByRole('menuitem', { name: 'Delete' }));
    const confirm = await screen.findByRole('dialog', { name: 'Delete SSO provider' });
    await user.click(within(confirm).getByRole('button', { name: 'Delete' }));
    await waitFor(() => expect(sso.remove).toHaveBeenCalledWith('p-okta'));
  });
});
