// @vitest-environment jsdom
import { Route, Routes } from 'react-router-dom';
import userEvent from '@testing-library/user-event';
import { screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { groupsApi, tenantsApi, usersApi } from '../../api/auth';
import { coreApi } from '../../api/core';
import { registryApi } from '../../api/registry';
import { P } from '../../auth/permissions';
import { UserFormPage } from '../../features/users/UserFormPage';
import { UserViewPage } from '../../features/users/UserViewPage';
import i18n from '../../i18n';
import { makeGroup, makeMe, makeTenant, makeUser } from './fixtures';
import { renderUi } from './render';

vi.mock('../../api/auth', async () => {
  const mocked = await import('./apiMock');
  return { authApi: mocked.authApi, usersApi: mocked.usersApi, groupsApi: mocked.groupsApi, tenantsApi: mocked.tenantsApi };
});
vi.mock('../../api/core', async () => {
  const mocked = await import('./apiMock');
  return { coreApi: mocked.coreApi, fileContentUrl: (id: string | null | undefined) => (id ? `/api/core/files/${id}/content` : undefined) };
});
vi.mock('../../api/registry', async () => {
  const mocked = await import('./apiMock');
  return { registryApi: mocked.registryApi };
});
vi.mock('../../api/client', async () => {
  const mocked = await import('./apiMock');
  return mocked.clientModule;
});

const acme = makeTenant({ id: 'ten-1', key: 'acme', name: 'Acme', childCount: 1 });
const beta = makeTenant({ id: 'ten-2', key: 'beta', name: 'Beta', parentTenantId: 'ten-1', parentTenantName: 'Acme', depth: 1, childCount: 1 });
const gamma = makeTenant({ id: 'ten-4', key: 'gamma', name: 'Gamma', parentTenantId: 'ten-2', parentTenantName: 'Beta', depth: 2 });
const home = makeTenant({ id: 'ten-0', key: 'default', name: 'Default', defaultTenant: true });

function visibleInput(elements: HTMLElement[]): HTMLElement {
  const input = elements.find((el) => el instanceof HTMLInputElement && el.type !== 'hidden');
  if (!input) throw new Error('visible input missing');
  return input;
}

beforeEach(async () => {
  await i18n.changeLanguage('en');
  vi.mocked(groupsApi.all).mockResolvedValue([makeGroup()]);
  vi.mocked(coreApi.customFields).mockResolvedValue([]);
  vi.mocked(registryApi.permissions).mockResolvedValue([]);
  vi.mocked(coreApi.customFieldValues).mockResolvedValue([]);
  vi.mocked(tenantsApi.all).mockResolvedValue([acme, beta, gamma, home]);
  vi.mocked(tenantsApi.update).mockImplementation(async (id) => ({ ...beta, id }));
  vi.mocked(tenantsApi.lock).mockResolvedValue({ ...acme, status: 'LOCKED' });
  vi.mocked(usersApi.create).mockResolvedValue(makeUser());
  vi.mocked(usersApi.update).mockResolvedValue(makeUser());
});

afterEach(() => {
  vi.clearAllMocks();
});

describe('authorized tenants of a user', () => {
  it('creates a user with extra tenants besides the current one', async () => {
    const userEvents = userEvent.setup();
    renderUi(<UserFormPage />, { route: '/users/new' });
    expect(await screen.findByText('New users belong to the tenant you are working in: Acme.')).toBeInTheDocument();
    const picker = visibleInput(screen.getAllByLabelText(/Additional authorized tenants/));
    await userEvents.click(picker);
    const options = await screen.findAllByRole('option');
    expect(options.map((o) => o.textContent)).not.toContain('Acme (acme)');
    await userEvents.click(screen.getByRole('option', { name: /Gamma/ }));
    await userEvents.type(screen.getByRole('textbox', { name: /Username/ }), 'grace.hopper');
    await userEvents.type(screen.getByLabelText(/^Name/), 'Grace Hopper');
    await userEvents.type(screen.getByLabelText(/E-mail/), 'grace@acme.test');
    await userEvents.type(screen.getByLabelText(/^Password/), 'Correct1!');
    await userEvents.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(usersApi.create).toHaveBeenCalledWith(expect.objectContaining({ tenantIds: ['ten-4'] })));
  });

  it('edits the extra tenants and keeps an already-granted locked one', async () => {
    const userEvents = userEvent.setup();
    vi.mocked(usersApi.get).mockResolvedValue(
      makeUser({
        tenantIds: ['ten-1', 'ten-3'],
        tenants: [
          { id: 'ten-1', key: 'acme', name: 'Acme' },
          { id: 'ten-3', key: 'old', name: 'Old' },
        ],
      }),
    );
    renderUi(
      <Routes>
        <Route path="/users/:id/edit" element={<UserFormPage />} />
      </Routes>,
      { route: '/users/user-2/edit' },
    );
    expect((await screen.findAllByText('Old (old)')).length).toBeGreaterThan(0);
    await userEvents.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(usersApi.update).toHaveBeenCalledWith('user-2', expect.objectContaining({ tenantIds: ['ten-3'] })));
  });

  it('shows the tenants read-only and sends none without TENANT_LIST + TENANT_EDIT', async () => {
    const userEvents = userEvent.setup();
    vi.mocked(usersApi.get).mockResolvedValue(
      makeUser({
        tenantIds: ['ten-1', 'ten-2'],
        tenants: [
          { id: 'ten-1', key: 'acme', name: 'Acme' },
          { id: 'ten-2', key: 'beta', name: 'Beta' },
        ],
      }),
    );
    const me = makeMe({ permissions: Object.values(P).filter((p) => p !== P.TENANT_EDIT) });
    renderUi(
      <Routes>
        <Route path="/users/:id/edit" element={<UserFormPage />} />
      </Routes>,
      { route: '/users/user-2/edit', me },
    );
    expect(await screen.findByText('Acme, Beta')).toBeInTheDocument();
    await userEvents.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(usersApi.update).toHaveBeenCalled());
    expect(vi.mocked(usersApi.update).mock.calls[0][1]).not.toHaveProperty('tenantIds');
  });

  it('lists the authorized tenants on the user page', async () => {
    vi.mocked(usersApi.get).mockResolvedValue(
      makeUser({
        tenantIds: ['ten-1', 'ten-2'],
        tenants: [
          { id: 'ten-1', key: 'acme', name: 'Acme' },
          { id: 'ten-2', key: 'beta', name: 'Beta' },
        ],
      }),
    );
    renderUi(
      <Routes>
        <Route path="/users/:id" element={<UserViewPage />} />
      </Routes>,
      { route: '/users/user-2' },
    );
    expect(await screen.findByText('Authorized tenants')).toBeInTheDocument();
    expect(screen.getByText('Beta')).toBeInTheDocument();
  });
});
