// @vitest-environment jsdom
import { Route, RouterProvider, Routes, createMemoryRouter } from 'react-router-dom';
import userEvent from '@testing-library/user-event';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { authApi, groupsApi, tenantsApi, usersApi } from '../../api/auth';
import { coreApi } from '../../api/core';
import { registryApi } from '../../api/registry';
import { tokenStore } from '../../auth/tokenStore';
import { useBrandingContext } from '../../branding/BrandingContext';
import { GroupsPage } from '../../features/groups/GroupsPage';
import { EditModuleModal } from '../../features/modules/EditModuleModal';
import { ModulesPage } from '../../features/modules/ModulesPage';
import { ProfilePage } from '../../features/profile/ProfilePage';
import { TenantsPage } from '../../features/tenants/TenantsPage';
import { useSwitchTenant } from '../../features/tenants/useSwitchTenant';
import { SearchInput } from '../../components/SearchInput';
import { AppLayout } from '../../layout/AppLayout';
import { router } from '../../router';
import i18n from '../../i18n';
import {
  makeAccessibleTenant,
  makeGroup,
  makeMe,
  makeModule,
  makeTenant,
  makeUiModule,
  makeUser,
  meTenant,
  pageOf,
} from './fixtures';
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

const user = makeUser();
const group = makeGroup();
const frozen = makeGroup({ id: 'g-locked', name: 'Frozen', status: 'LOCKED', permissions: ['AUDIT_LIST'], systemGroup: false, root: false });
const rootGroup = makeGroup({ id: 'g-root', name: 'Root Group', root: true, systemGroup: true, status: 'ACTIVE', permissions: [] });
const tenant = makeTenant();
const otherTenant = makeTenant({ id: 'ten-2', key: 'beta', name: 'Beta', status: 'ACTIVE', showAds: true, analyticsId: 'G-1', emailUseTenantConfig: true, userCount: 0 });
const lockedTenant = makeTenant({ id: 'ten-3', key: 'old', name: 'Old', status: 'LOCKED' });
const moduleUp = makeModule();
const moduleDown = makeModule({
  id: 'mod-2',
  key: 'billing',
  name: 'Billing',
  enabled: false,
  healthStatus: 'DOWN',
  version: null,
  description: null,
  lastHealthError: 'connection refused',
  lastHealthCheckAt: null,
  uiUrl: null,
  menuItems: [],
  permissions: [],
  icon: null,
});

function seed() {
  vi.mocked(usersApi.get).mockResolvedValue(user);
  vi.mocked(usersApi.update).mockResolvedValue(user);
  vi.mocked(groupsApi.list).mockResolvedValue(pageOf([group, rootGroup, frozen]));
  vi.mocked(groupsApi.get).mockResolvedValue(group);
  vi.mocked(groupsApi.members).mockResolvedValue([user]);
  vi.mocked(groupsApi.all).mockResolvedValue([group, rootGroup, frozen]);
  vi.mocked(groupsApi.update).mockResolvedValue(group);
  vi.mocked(groupsApi.lock).mockResolvedValue({ ...group, status: 'LOCKED' });
  vi.mocked(groupsApi.unlock).mockResolvedValue({ ...frozen, status: 'ACTIVE' });
  vi.mocked(groupsApi.remove).mockResolvedValue(undefined as never);
  vi.mocked(tenantsApi.list).mockResolvedValue(pageOf([tenant, otherTenant, lockedTenant]));
  vi.mocked(tenantsApi.all).mockResolvedValue([tenant, otherTenant, lockedTenant]);
  vi.mocked(authApi.myTenants).mockResolvedValue([
    makeAccessibleTenant({ home: true, current: true }),
    makeAccessibleTenant({ id: 'ten-2', key: 'beta', name: 'Beta', parentTenantId: 'ten-1', depth: 1 }),
  ]);
  vi.mocked(tenantsApi.update).mockResolvedValue(tenant);
  vi.mocked(tenantsApi.lock).mockResolvedValue({ ...otherTenant, status: 'LOCKED' });
  vi.mocked(tenantsApi.unlock).mockResolvedValue({ ...lockedTenant, status: 'ACTIVE' });
  vi.mocked(tenantsApi.remove).mockResolvedValue(undefined as never);
  vi.mocked(registryApi.modules).mockResolvedValue([moduleUp, moduleDown]);
  vi.mocked(registryApi.uiModules).mockResolvedValue([makeUiModule()]);
  vi.mocked(registryApi.update).mockResolvedValue(moduleUp);
  vi.mocked(registryApi.enable).mockResolvedValue({ ...moduleDown, enabled: true });
  vi.mocked(registryApi.disable).mockResolvedValue({ ...moduleUp, enabled: false });
  vi.mocked(registryApi.refreshManifest).mockResolvedValue(moduleUp);
  vi.mocked(registryApi.healthCheck).mockImplementation(async (id: string) => (id === moduleUp.id ? moduleUp : moduleDown));
  vi.mocked(registryApi.remove).mockResolvedValue(undefined as never);
  vi.mocked(coreApi.customFields).mockResolvedValue([]);
  vi.mocked(coreApi.customFieldValues).mockResolvedValue([]);
  vi.mocked(authApi.updateMe).mockResolvedValue(makeMe());
  vi.mocked(authApi.reissueSession).mockResolvedValue({
    accessToken: 'a',
    refreshToken: 'r',
    tokenType: 'Bearer',
    expiresIn: 60,
    user: makeMe({ tenant: { ...meTenant, id: 'ten-2', name: 'Beta', key: 'beta' } }),
  });
  vi.mocked(authApi.switchTenant).mockResolvedValue({
    accessToken: 'a',
    refreshToken: 'r',
    tokenType: 'Bearer',
    expiresIn: 60,
    user: makeMe({ tenant: { ...meTenant, id: 'ten-2', name: 'Beta', key: 'beta' } }),
  });
}

async function pick(name: string) {
  await screen.findAllByRole('menuitem', { name, hidden: true });
  const menus = [...document.querySelectorAll('[role="menu"]')];
  const menu = menus[menus.length - 1];
  const item = [...menu.querySelectorAll('[role="menuitem"]')].find((el) => el.textContent?.includes(name));
  if (!(item instanceof HTMLElement)) throw new Error(`missing menu item ${name}`);
  fireEvent.click(item);
}

async function confirm(name: string) {
  const userEvents = userEvent.setup();
  const buttons = await screen.findAllByRole('button', { name });
  await userEvents.click(buttons[buttons.length - 1]);
}

beforeEach(async () => {
  await i18n.changeLanguage('en');
  seed();
});

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('row actions that the main walk does not open', () => {
  it('toggles, refreshes, checks, edits and deletes a module', async () => {
    const userEvents = userEvent.setup();
    renderUi(<ModulesPage />);
    expect(await screen.findByText('Tasks')).toBeInTheDocument();
    await userEvents.click(screen.getAllByRole('button', { name: /permissions/ })[0]);
    await userEvents.click(screen.getByRole('switch', { name: 'Enable or disable Tasks' }));
    await waitFor(() => expect(registryApi.disable).toHaveBeenCalledWith(moduleUp.id));
    await userEvents.click(screen.getByRole('switch', { name: 'Enable or disable Billing' }));
    await waitFor(() => expect(registryApi.enable).toHaveBeenCalledWith(moduleDown.id));

    vi.mocked(registryApi.refreshManifest).mockRejectedValueOnce(new Error('manifest down'));
    await userEvents.click(screen.getByRole('button', { name: 'More actions for Tasks' }));
    await pick('Refresh manifest');
    await waitFor(() => expect(registryApi.refreshManifest).toHaveBeenCalled());
    await userEvents.click(screen.getByRole('button', { name: 'More actions for Tasks' }));
    await pick('Refresh manifest');
    await userEvents.click(screen.getByRole('button', { name: 'More actions for Billing' }));
    await pick('Run health check');
    await waitFor(() => expect(registryApi.healthCheck).toHaveBeenCalled());
    await userEvents.click(screen.getByRole('button', { name: 'More actions for Tasks' }));
    await pick('Run health check');
    await waitFor(() => expect(vi.mocked(registryApi.healthCheck).mock.calls.length).toBeGreaterThan(1));

    renderUi(<EditModuleModal module={moduleUp} onClose={vi.fn()} />);
    const dialogs = await screen.findAllByRole('dialog');
    const dialog = dialogs.find((el) => within(el).queryAllByRole('button', { name: 'Save' }).length > 0);
    if (!dialog) throw new Error('edit dialog missing');
    vi.mocked(registryApi.update).mockRejectedValueOnce(new Error('conflict'));
    await userEvents.click(within(dialog).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(registryApi.update).toHaveBeenCalledTimes(1));
    await userEvents.click(within(dialog).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(registryApi.update).toHaveBeenCalledTimes(2));

    await userEvents.click(screen.getByRole('button', { name: 'More actions for Tasks' }));
    await pick('Delete');
    await confirm('Delete');
    await waitFor(() => expect(registryApi.remove).toHaveBeenCalled());
  });

  it('locks, unlocks and deletes a group, including a rejected lock', async () => {
    const userEvents = userEvent.setup();
    renderUi(<GroupsPage />);
    expect(await screen.findByText('Admins')).toBeInTheDocument();
    vi.mocked(groupsApi.lock).mockRejectedValueOnce(new Error('no'));
    await userEvents.click(screen.getByRole('button', { name: 'More actions for Admins' }));
    await pick('Lock');
    await confirm('Lock');
    await waitFor(() => expect(groupsApi.lock).toHaveBeenCalled());
    await userEvents.click(screen.getByRole('button', { name: 'More actions for Admins' }));
    await pick('Lock');
    await confirm('Lock');
    await userEvents.click(screen.getByRole('button', { name: 'More actions for Frozen' }));
    await pick('Unlock');
    await confirm('Unlock');
    await waitFor(() => expect(groupsApi.unlock).toHaveBeenCalled());
    await userEvents.click(screen.getByRole('button', { name: 'More actions for Admins' }));
    await pick('Delete');
    await confirm('Delete');
    await waitFor(() => expect(groupsApi.remove).toHaveBeenCalled());
    await userEvents.click(screen.getByRole('button', { name: 'New group' }));
    expect(screen.getAllByRole('heading', { name: /group/i }).length).toBeGreaterThan(0);
  });

  it('locks, unlocks, switches and deletes a tenant', async () => {
    const userEvents = userEvent.setup();
    renderUi(<TenantsPage />);
    expect(await screen.findByText('Beta')).toBeInTheDocument();
    await userEvents.click(screen.getByRole('button', { name: 'More actions for Beta' }));
    await pick('Lock');
    await confirm('Lock');
    await waitFor(() => expect(tenantsApi.lock).toHaveBeenCalled());
    await userEvents.click(screen.getByRole('button', { name: 'More actions for Old' }));
    await pick('Unlock');
    await confirm('Unlock');
    await waitFor(() => expect(tenantsApi.unlock).toHaveBeenCalled());
    await userEvents.click(screen.getByRole('button', { name: 'More actions for Beta' }));
    await pick('Delete');
    await confirm('Delete');
    await waitFor(() => expect(tenantsApi.remove).toHaveBeenCalled());
    await userEvents.click(screen.getByRole('button', { name: 'More actions for Beta' }));
    await pick('Edit');
    expect(await screen.findByRole('dialog')).toBeInTheDocument();
  });

  it('moves the signed-in user to another tenant from the profile', async () => {
    const userEvents = userEvent.setup();
    renderUi(<ProfilePage />);
    expect(await screen.findByDisplayValue('Ada Lovelace')).toBeInTheDocument();
    vi.mocked(authApi.updateMe).mockRejectedValueOnce(new Error('denied'));
    const tenantSelect = screen.getByRole('combobox', { name: /Move to another tenant/ });
    await userEvents.click(tenantSelect);
    fireEvent.click(await screen.findByRole('option', { name: /Beta/, hidden: true }));
    await userEvents.click(screen.getByRole('button', { name: 'Move' }));
    await waitFor(() => expect(authApi.updateMe).toHaveBeenCalled());
    vi.mocked(authApi.updateMe).mockResolvedValue(makeMe());
    await userEvents.click(screen.getByRole('button', { name: 'Move' }));
    await waitFor(() => expect(authApi.reissueSession).toHaveBeenCalled());
  });

  it('handles module iframe messages and an offline probe', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => ({ status: 503 })));
    const memory = createMemoryRouter(router.routes, { initialEntries: ['/m/tasks/board'] });
    renderUi(<RouterProvider router={memory} />, { withRouter: false });
    const frame = await screen.findByTitle('Tasks');
    expect(frame.tagName).toBe('IFRAME');
    const source = (frame as HTMLIFrameElement).contentWindow;
    const post = (data: unknown) => {
      window.dispatchEvent(new MessageEvent('message', { data, origin: window.location.origin, source }));
    };
    post({ type: 'olympus:ready' });
    post({ type: 'olympus:token-request' });
    post({ type: 'olympus:notify', level: 'error', message: 'module failed' });
    post({ type: 'olympus:notify', level: 'success', message: 'module saved' });
    post({ type: 'olympus:navigate', path: 'board', scope: 'module' });
    post({ type: 'not-a-message' });
    expect(await screen.findByRole('button', { name: 'Reload module' })).toBeInTheDocument();
    await userEvent.setup().click(screen.getByRole('button', { name: 'Reload module' }));
  });

  it('exercises shell callbacks, the default branding context and a failed tenant switch', async () => {
    expect(tokenStore.getClaims()).toBeNull();
    function DefaultBranding() {
      const ctx = useBrandingContext();
      ctx.setLoginPreview(null);
      return <span>{ctx.branding.appName}</span>;
    }
    render(<DefaultBranding />);

    const userEvents = userEvent.setup();
    renderUi(
      <Routes>
        <Route element={<AppLayout />} path="/">
          <Route index element={<div>inside</div>} />
        </Route>
      </Routes>,
    );
    const skip = screen.getByRole('link', { name: 'Skip to content' });
    fireEvent.focus(skip);
    fireEvent.blur(skip);
    await userEvents.click(screen.getByRole('button', { name: 'Collapse sidebar' }));
    const burger = screen.queryByRole('button', { name: /navigation/i, hidden: true });
    if (burger) fireEvent.click(burger);
    await userEvents.click(screen.getByRole('link', { name: 'Dashboard' }));
    renderUi(<SearchInput value="" onChange={vi.fn()} />);
    const search = screen.getAllByRole('textbox', { name: 'Search' }).at(-1);
    if (!search) throw new Error('search box missing');
    await userEvents.type(search, 'ada');
    await userEvents.click(screen.getAllByRole('button', { name: 'Clear' }).at(-1)!);

    function Switcher() {
      const mutation = useSwitchTenant();
      return <button onClick={() => mutation.mutate('ten-2')}>switch-now</button>;
    }
    vi.mocked(authApi.switchTenant).mockRejectedValueOnce(new Error('nope'));
    renderUi(<Switcher />);
    await userEvents.click(screen.getByRole('button', { name: 'switch-now' }));
    await waitFor(() => expect(authApi.switchTenant).toHaveBeenCalledWith('ten-2'));
  });
});
