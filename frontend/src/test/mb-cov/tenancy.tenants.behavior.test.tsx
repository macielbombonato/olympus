// @vitest-environment jsdom
import userEvent from '@testing-library/user-event';
import { screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { authApi, groupsApi, tenantsApi, usersApi } from '../../api/auth';
import { coreApi } from '../../api/core';
import { registryApi } from '../../api/registry';
import { TenantsPage } from '../../features/tenants/TenantsPage';
import { TenantSwitcher } from '../../layout/HeaderControls';
import i18n from '../../i18n';
import { makeAccessibleTenant, makeGroup, makeMe, makeTenant, makeUser, meTenant, pageOf } from './fixtures';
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

describe('header tenant switcher', () => {
  it('stays a plain badge when the user can only enter the current tenant', async () => {
    vi.mocked(authApi.myTenants).mockResolvedValue([makeAccessibleTenant({ home: true, current: true })]);
    renderUi(<TenantSwitcher />);
    await waitFor(() => expect(authApi.myTenants).toHaveBeenCalled());
    expect(screen.getByText('Acme')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Switch tenant' })).not.toBeInTheDocument();
  });

  it('lists the accessible tree with the home marker and switches', async () => {
    const userEvents = userEvent.setup();
    vi.mocked(authApi.myTenants).mockResolvedValue([
      makeAccessibleTenant({ id: 'ten-9', key: 'holding', name: 'Holding', home: true }),
      makeAccessibleTenant({ current: true, parentTenantId: 'ten-9', depth: 1 }),
    ]);
    vi.mocked(authApi.switchTenant).mockResolvedValue({
      accessToken: 'a',
      refreshToken: 'r',
      tokenType: 'Bearer',
      expiresIn: 60,
      user: makeMe({ tenant: { ...meTenant, id: 'ten-9', name: 'Holding', key: 'holding' } }),
    });
    renderUi(<TenantSwitcher />);
    await userEvents.click(await screen.findByRole('button', { name: 'Switch tenant' }));
    const child = await screen.findByRole('menuitem', { name: /Acme/ });
    expect(child.getAttribute('style')).toContain('16px');
    const holding = screen.getByRole('menuitem', { name: /Holding/ });
    expect(within(holding).getByText('home')).toBeInTheDocument();
    await userEvents.click(child);
    expect(authApi.switchTenant).not.toHaveBeenCalled();
    await userEvents.click(await screen.findByRole('button', { name: 'Switch tenant' }));
    await userEvents.click(await screen.findByRole('menuitem', { name: /Holding/ }));
    await waitFor(() => expect(authApi.switchTenant).toHaveBeenCalledWith('ten-9'));
  });
});

describe('tenant administration hierarchy', () => {
  it('shows masters, blocked children and the delete/switch rules', async () => {
    const userEvents = userEvent.setup();
    const blocked = { ...beta, effectiveStatus: 'LOCKED' as const, blockedByTenantName: 'Acme' };
    vi.mocked(tenantsApi.list).mockResolvedValue(pageOf([{ ...acme, status: 'LOCKED', effectiveStatus: 'LOCKED' }, blocked, home]));
    renderUi(<TenantsPage />, { me: makeMe({ tenant: { ...meTenant, id: 'ten-0', key: 'default', name: 'Default' } }) });
    expect(await screen.findByText('Blocked by master')).toBeInTheDocument();
    expect(screen.getByRole('columnheader', { name: 'Master' })).toBeInTheDocument();

    await userEvents.click(screen.getByRole('button', { name: /Acme/ }));
    expect(await screen.findByText('Move or delete its child tenants first')).toBeInTheDocument();
    expect(screen.getByRole('menuitem', { name: 'Delete' })).toBeDisabled();
    await userEvents.keyboard('{Escape}');

    await userEvents.click(screen.getByRole('button', { name: /Beta/ }));
    expect(await screen.findByRole('menuitem', { name: 'Switch to this tenant' })).toBeDisabled();
    await userEvents.keyboard('{Escape}');
  });

  it('warns that locking a master blocks its children', async () => {
    const userEvents = userEvent.setup();
    vi.mocked(tenantsApi.list).mockResolvedValue(pageOf([acme, beta, home]));
    renderUi(<TenantsPage />, { me: makeMe({ tenant: { ...meTenant, id: 'ten-0', key: 'default', name: 'Default' } }) });
    await userEvents.click(await screen.findByRole('button', { name: /Acme/ }));
    await userEvents.click(await screen.findByRole('menuitem', { name: 'Lock' }));
    expect(await screen.findByText(/Its child tenant will be blocked too/)).toBeInTheDocument();
    await userEvents.click(screen.getByRole('button', { name: 'Lock' }));
    await waitFor(() => expect(tenantsApi.lock).toHaveBeenCalledWith('ten-1'));
  });

  it('refuses to delete the default tenant', async () => {
    const userEvents = userEvent.setup();
    vi.mocked(tenantsApi.list).mockResolvedValue(pageOf([home]));
    renderUi(<TenantsPage />);
    await userEvents.click(await screen.findByRole('button', { name: /Default/ }));
    expect(await screen.findByText('The default tenant cannot be deleted')).toBeInTheDocument();
  });

  it('offers masters without the tenant itself or its descendants and saves the choice', async () => {
    const userEvents = userEvent.setup();
    vi.mocked(tenantsApi.list).mockResolvedValue(pageOf([acme, beta, gamma, home]));
    renderUi(<TenantsPage />);
    await userEvents.click((await screen.findAllByText('Beta'))[0]);
    const dialog = await screen.findByRole('dialog');
    const master = visibleInput(within(dialog).getAllByLabelText(/Master tenant/));
    await waitFor(() => expect(master).toHaveValue('Acme (acme)'));
    await userEvents.click(master);
    const options = await screen.findAllByRole('option');
    const labels = options.map((o) => o.textContent);
    expect(labels).toContain('Default (default)');
    expect(labels.some((l) => l?.includes('Beta') || l?.includes('Gamma'))).toBe(false);
    await userEvents.click(screen.getByRole('option', { name: 'Default (default)' }));
    await userEvents.click(within(dialog).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(tenantsApi.update).toHaveBeenCalledWith('ten-2', expect.objectContaining({ parentTenantId: 'ten-0' })));
  });

  it('keeps the default tenant at the top of the tree', async () => {
    const userEvents = userEvent.setup();
    vi.mocked(tenantsApi.list).mockResolvedValue(pageOf([home]));
    renderUi(<TenantsPage />);
    await userEvents.click(await screen.findByText('Default'));
    const dialog = await screen.findByRole('dialog');
    expect(visibleInput(within(dialog).getAllByLabelText(/Master tenant/))).toBeDisabled();
    expect(within(dialog).getByText('The default tenant cannot have a master tenant.')).toBeInTheDocument();
  });

  it('keeps a locked current master selectable while editing', async () => {
    const userEvents = userEvent.setup();
    const orphan = makeTenant({ id: 'ten-5', key: 'orphan', name: 'Orphan', parentTenantId: 'ten-3', parentTenantName: 'Old', depth: 1 });
    vi.mocked(tenantsApi.list).mockResolvedValue(pageOf([orphan]));
    renderUi(<TenantsPage />);
    await userEvents.click(await screen.findByText('Orphan'));
    const dialog = await screen.findByRole('dialog');
    await waitFor(() => expect(visibleInput(within(dialog).getAllByLabelText(/Master tenant/))).toHaveValue('Old'));
  });
});

