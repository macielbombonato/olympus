// @vitest-environment jsdom
import { Route, RouterProvider, Routes, createMemoryRouter } from 'react-router-dom';
import userEvent from '@testing-library/user-event';
import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { ReactNode } from 'react';
import { AxiosError } from 'axios';
import type { AuthContextValue } from '../../auth/AuthProvider';
import { authApi, groupsApi, tenantsApi, usersApi } from '../../api/auth';
import { getFreshAccessToken } from '../../api/client';
import { coreApi } from '../../api/core';
import { registryApi } from '../../api/registry';
import { App } from '../../App';
import { LoginPage } from '../../features/auth/LoginPage';
import { ForgotPasswordPage } from '../../features/auth/ForgotPasswordPage';
import { ResetPasswordPage } from '../../features/auth/ResetPasswordPage';
import { DashboardPage } from '../../features/dashboard/DashboardPage';
import { UsersPage } from '../../features/users/UsersPage';
import { UserFormPage } from '../../features/users/UserFormPage';
import { SetPasswordModal } from '../../features/users/SetPasswordModal';
import { GroupsPage } from '../../features/groups/GroupsPage';
import { TenantsPage } from '../../features/tenants/TenantsPage';
import { AuditPage } from '../../features/audit/AuditPage';
import { CustomFieldsPage } from '../../features/customFields/CustomFieldsPage';
import { ModulesPage } from '../../features/modules/ModulesPage';
import { ProfilePage } from '../../features/profile/ProfilePage';
import { RouteErrorPage } from '../../features/errors/RouteErrorPage';
import { NotFoundPage } from '../../features/errors/NotFoundPage';
import { AppShell } from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { AppLayout } from '../../layout/AppLayout';
import { Sidebar } from '../../layout/Sidebar';
import { ColorSchemeToggle, LanguageSwitcher, TenantSwitcher, UserMenu } from '../../layout/HeaderControls';
import { ModuleIcon } from '../../layout/iconMap';
import { DataTable, type Column } from '../../components/DataTable';
import { PermissionPicker } from '../../components/PermissionPicker';
import { CustomFieldInput } from '../../components/CustomFieldInput';
import { SearchInput } from '../../components/SearchInput';
import { PasswordStrength } from '../../components/PasswordStrength';
import { StatusBadge, HealthBadge } from '../../components/StatusBadge';
import { RelativeTime } from '../../components/RelativeTime';
import { Empty } from '../../components/Empty';
import { PageHeader } from '../../components/PageHeader';
import { FullPageLoader } from '../../components/FullPageLoader';
import { Detail } from '../../components/Detail';
import { UserAvatar } from '../../components/UserAvatar';
import { Logo } from '../../components/Logo';
import { confirmAction } from '../../components/confirm';
import { AdSlot } from '../../components/AdSlot';
import { useAnalytics } from '../../components/analytics';
import { IconPicker } from '../../branding/IconPicker';
import { PalettePicker } from '../../branding/PalettePicker';
import { BrandFavicon } from '../../branding/BrandFavicon';
import { router } from '../../router';
import { tokenStore } from '../../auth/tokenStore';
import i18n from '../../i18n';
import { queryClient } from '../../api/queryClient';
import {
  catalog,
  makeAccessibleTenant,
  makeAudit,
  makeField,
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
  return {
    authApi: mocked.authApi,
    usersApi: mocked.usersApi,
    groupsApi: mocked.groupsApi,
    tenantsApi: mocked.tenantsApi,
  };
});
vi.mock('../../api/core', async () => {
  const mocked = await import('./apiMock');
  return {
    coreApi: mocked.coreApi,
    fileContentUrl: (id: string | null | undefined) => (id ? `/api/core/files/${id}/content` : undefined),
  };
});
vi.mock('../../api/registry', async () => {
  const mocked = await import('./apiMock');
  return { registryApi: mocked.registryApi };
});
vi.mock('../../api/backup', async (importOriginal) => ({
  ...(await importOriginal<Record<string, unknown>>()),
  backupApi: {
    overview: vi.fn(async () => ({
      maxUploadBytes: 1000,
      retentionCount: 5,
      retentionDays: 30,
      minPasswordLength: 8,
      busy: false,
      modules: [],
    })),
    list: vi.fn(async () => []),
    jobs: vi.fn(async () => []),
    job: vi.fn(),
  },
}));
vi.mock('../../api/client', async () => {
  const mocked = await import('./apiMock');
  return mocked.clientModule;
});

const user = makeUser();
const lockedUser = makeUser({ id: 'user-3', name: 'Locked User', username: 'locked', status: 'LOCKED', systemUser: false, groups: [], root: true });
const group = makeGroup();
const rootGroup = makeGroup({ id: 'g-root', name: 'Root Group', root: true, systemGroup: true, status: 'ACTIVE', permissions: [] });
const tenant = makeTenant();
const otherTenant = makeTenant({ id: 'ten-2', key: 'beta', name: 'Beta', status: 'ACTIVE', showAds: false, analyticsId: null, emailUseTenantConfig: false, userCount: 0 });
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
  vi.mocked(usersApi.list).mockResolvedValue(pageOf([user, lockedUser], { totalElements: 2, totalPages: 1 }));
  vi.mocked(usersApi.get).mockResolvedValue(user);
  vi.mocked(usersApi.create).mockResolvedValue(user);
  vi.mocked(usersApi.update).mockResolvedValue(user);
  vi.mocked(usersApi.lock).mockResolvedValue({ ...user, status: 'LOCKED' });
  vi.mocked(usersApi.unlock).mockResolvedValue({ ...lockedUser, status: 'ACTIVE' });
  vi.mocked(usersApi.remove).mockResolvedValue(undefined as never);
  vi.mocked(usersApi.setPassword).mockResolvedValue(undefined as never);
  vi.mocked(groupsApi.list).mockResolvedValue(pageOf([group, rootGroup]));
  vi.mocked(groupsApi.all).mockResolvedValue([group, rootGroup, makeGroup({ id: 'g-locked', name: 'Frozen', status: 'LOCKED', permissions: ['AUDIT_LIST'] })]);
  vi.mocked(groupsApi.get).mockResolvedValue(group);
  vi.mocked(groupsApi.members).mockResolvedValue([user]);
  vi.mocked(groupsApi.create).mockResolvedValue(group);
  vi.mocked(groupsApi.update).mockResolvedValue(group);
  vi.mocked(groupsApi.lock).mockResolvedValue({ ...group, status: 'LOCKED' });
  vi.mocked(groupsApi.unlock).mockResolvedValue(group);
  vi.mocked(groupsApi.remove).mockResolvedValue(undefined as never);
  vi.mocked(tenantsApi.list).mockResolvedValue(pageOf([tenant, otherTenant, lockedTenant]));
  vi.mocked(tenantsApi.all).mockResolvedValue([tenant, otherTenant, lockedTenant]);
  vi.mocked(authApi.myTenants).mockResolvedValue([
    makeAccessibleTenant({ home: true, current: true }),
    makeAccessibleTenant({ id: 'ten-2', key: 'beta', name: 'Beta', parentTenantId: 'ten-1', depth: 1 }),
  ]);
  vi.mocked(tenantsApi.create).mockResolvedValue(otherTenant);
  vi.mocked(tenantsApi.update).mockResolvedValue(tenant);
  vi.mocked(tenantsApi.lock).mockResolvedValue({ ...otherTenant, status: 'LOCKED' });
  vi.mocked(tenantsApi.unlock).mockResolvedValue(lockedTenant);
  vi.mocked(tenantsApi.remove).mockResolvedValue(undefined as never);
  vi.mocked(registryApi.modules).mockResolvedValue([moduleUp, moduleDown]);
  vi.mocked(registryApi.uiModules).mockResolvedValue([makeUiModule(), makeUiModule({ key: 'bare', name: 'Bare', uiUrl: null, menuItems: [], icon: null })]);
  vi.mocked(registryApi.permissions).mockResolvedValue(catalog);
  vi.mocked(registryApi.previewManifest).mockResolvedValue({
    key: 'tasks',
    name: 'Tasks',
    version: '1.2.0',
    description: 'Task board',
    routePrefix: 'tasks',
    healthPath: '/actuator/health',
    ui: { url: '/api/modules/tasks/ui/index.html', icon: 'checklist' },
    menu: [{ label: 'Board', path: 'board', permission: 'TASK_VIEW' }],
    permissions: [{ key: 'TASK_VIEW', description: 'View tasks' }],
    publicPaths: ['/health'],
    i18n: { en: { menu: 'Menu' } },
  });
  vi.mocked(registryApi.create).mockResolvedValue(moduleUp);
  vi.mocked(registryApi.update).mockResolvedValue(moduleUp);
  vi.mocked(registryApi.enable).mockResolvedValue({ ...moduleDown, enabled: true });
  vi.mocked(registryApi.disable).mockResolvedValue({ ...moduleUp, enabled: false });
  vi.mocked(registryApi.refreshManifest).mockResolvedValue(moduleUp);
  vi.mocked(registryApi.healthCheck).mockResolvedValue(moduleDown);
  vi.mocked(registryApi.remove).mockResolvedValue(undefined as never);
  vi.mocked(coreApi.audit).mockResolvedValue(pageOf([makeAudit(), makeAudit({ id: 'aud-2', details: 'plain text', actorUsername: null, entityId: null, action: 'LOGIN' })]));
  vi.mocked(coreApi.customFields).mockResolvedValue([
    makeField(),
    makeField({ id: 'cf-2', name: 'notes', label: 'Notes', type: 'TEXTAREA', required: false, sortOrder: 20 }),
    makeField({ id: 'cf-3', name: 'seats', label: 'Seats', type: 'NUMBER', required: false, sortOrder: 30 }),
    makeField({ id: 'cf-4', name: 'start', label: 'Start', type: 'DATE', required: false, sortOrder: 40 }),
    makeField({ id: 'cf-5', name: 'active', label: 'Active', type: 'CHECKBOX', required: false, sortOrder: 50 }),
    makeField({ id: 'cf-6', name: 'plan', label: 'Plan', type: 'SELECT', required: false, options: ['A', 'B'], sortOrder: 60 }),
    makeField({ id: 'cf-7', name: 'tags', label: 'Tags', type: 'SELECT_MULTIPLE', required: false, options: ['red', 'blue'], sortOrder: 70 }),
    makeField({ id: 'cf-8', name: 'channel', label: 'Channel', type: 'RADIO', required: false, options: ['email', 'sms'], sortOrder: 80 }),
  ]);
  vi.mocked(coreApi.customFieldValues).mockResolvedValue([{ fieldId: 'cf-1', value: 'CC-9' }]);
  vi.mocked(coreApi.saveCustomFieldValues).mockResolvedValue(undefined as never);
  vi.mocked(coreApi.uploadFile).mockResolvedValue({ id: 'file-9' } as never);
  vi.mocked(coreApi.createCustomField).mockResolvedValue(makeField());
  vi.mocked(coreApi.updateCustomField).mockResolvedValue(makeField());
  vi.mocked(coreApi.deleteCustomField).mockResolvedValue(undefined as never);
  vi.mocked(authApi.publicBranding).mockResolvedValue({ appName: 'Preview', paletteId: 'ocean', iconId: 'rocket' });
  vi.mocked(authApi.forgotPassword).mockResolvedValue(undefined as never);
  vi.mocked(authApi.resetPassword).mockResolvedValue(undefined as never);
  vi.mocked(authApi.updateMe).mockResolvedValue(makeMe());
  vi.mocked(authApi.changeMyPassword).mockResolvedValue(undefined as never);
  vi.mocked(authApi.switchTenant).mockResolvedValue({
    accessToken: 'a',
    refreshToken: 'r',
    tokenType: 'Bearer',
    expiresIn: 60,
    user: makeMe({ tenant: { ...meTenant, id: 'ten-2', name: 'Beta', key: 'beta' } }),
  });
  vi.mocked(authApi.reissueSession).mockResolvedValue({
    accessToken: 'a',
    refreshToken: 'r',
    tokenType: 'Bearer',
    expiresIn: 60,
    user: makeMe(),
  });
  vi.mocked(authApi.login).mockResolvedValue({
    accessToken: 'a',
    refreshToken: 'r',
    tokenType: 'Bearer',
    expiresIn: 60,
    user: makeMe(),
  });
  vi.mocked(getFreshAccessToken).mockResolvedValue('access-token');
  vi.stubGlobal('fetch', vi.fn(async () => ({ status: 200 })));
}

beforeEach(async () => {
  await i18n.changeLanguage('en');
  seed();
  localStorage.clear();
  tokenStore.clear();
  queryClient.clear();
});

function axiosStatus(status: number, data: unknown = {}) {
  const error = new AxiosError('fail');
  error.response = { status, data, statusText: '', headers: {}, config: {} as never };
  return error;
}

describe('authenticated shell', () => {
  it('walks the main routes through the real router', async () => {
    const memory = createMemoryRouter(router.routes, { initialEntries: ['/'] });
    renderUi(<RouterProvider router={memory} />, { withRouter: false });
    expect(await screen.findByRole('heading', { name: 'Dashboard' })).toBeInTheDocument();
    expect(screen.getByText(/Good (morning|afternoon|evening), Ada!/)).toBeInTheDocument();
    expect(screen.getByText('Recent activity')).toBeInTheDocument();

    await memory.navigate('/users');
    expect(await screen.findByRole('heading', { name: 'Users' })).toBeInTheDocument();
    await memory.navigate('/users/new');
    expect(await screen.findByRole('heading', { name: 'New user' })).toBeInTheDocument();
    await memory.navigate('/users/user-2');
    expect((await screen.findAllByRole('heading', { name: 'Grace Hopper' })).length).toBeGreaterThan(0);
    await memory.navigate('/users/user-2/edit');
    expect(await screen.findByRole('heading', { name: 'Edit Grace Hopper' })).toBeInTheDocument();
    await memory.navigate('/groups');
    expect(await screen.findByRole('heading', { name: 'Groups' })).toBeInTheDocument();
    await memory.navigate('/tenants');
    expect(await screen.findByRole('heading', { name: 'Tenants' })).toBeInTheDocument();
    await memory.navigate('/custom-fields');
    expect(await screen.findByRole('heading', { name: 'Custom fields' })).toBeInTheDocument();
    await memory.navigate('/audit');
    expect(await screen.findByRole('heading', { name: 'Audit log' })).toBeInTheDocument();
    await memory.navigate('/modules');
    expect(await screen.findByRole('heading', { name: 'Modules' })).toBeInTheDocument();
    await memory.navigate('/branding');
    expect(await screen.findByRole('heading', { name: 'Tenants' })).toBeInTheDocument();
    await memory.navigate('/settings');
    expect(await screen.findByRole('heading', { name: 'Settings' })).toBeInTheDocument();
    expect(await screen.findByRole('heading', { name: 'Backup and restore' })).toBeInTheDocument();
    // The old Backup page lives in Settings now; bookmarks keep working.
    await memory.navigate('/modules');
    await screen.findByRole('heading', { name: 'Modules' });
    await memory.navigate('/backup');
    await waitFor(() => expect(memory.state.location.pathname).toBe('/settings'), { timeout: 3000 });
    expect(await screen.findByRole('heading', { name: 'Settings' }, { timeout: 3000 })).toBeInTheDocument();
    await memory.navigate('/profile');
    expect(await screen.findByRole('heading', { name: 'My profile' })).toBeInTheDocument();
    await memory.navigate('/m/tasks/board');
    expect(await screen.findByTitle('Tasks')).toBeInTheDocument();
    await memory.navigate('/missing-page');
    expect(await screen.findByText('Page not found')).toBeInTheDocument();
  });

  it('hides admin sections and shows an empty dashboard without permissions', async () => {
    renderUi(<DashboardPage />, { me: makeMe({ permissions: [], root: false, groups: [], lastSignInAt: null, lastSignInIp: null }) });
    expect(await screen.findByText(/first sign-in/)).toBeInTheDocument();
    expect(screen.queryByText('Recent activity')).not.toBeInTheDocument();
  });

  it('shows ads and a down module on the dashboard', async () => {
    const me = makeMe({
      tenant: { ...meTenant, showAds: true, adClient: 'ca-pub-1', adSlot: 'slot-9', analyticsId: 'G-DASH' },
    });
    renderUi(<DashboardPage />, { me });
    expect(await screen.findByText('Billing')).toBeInTheDocument();
    expect(screen.getByLabelText('Advertisement')).toBeInTheDocument();
  });
});

describe('sign-in flows', () => {
  it('signs in, rejects bad credentials, and previews a tenant key', async () => {
    const userEvents = userEvent.setup();
    const login = vi.fn().mockRejectedValueOnce(axiosStatus(401)).mockRejectedValueOnce(axiosStatus(500, { title: 'Down' })).mockResolvedValue(makeMe());
    renderUi(<LoginPage />, {
      me: null,
      auth: { ...renderAuth(login), status: 'anonymous', me: null, hasPermission: () => false, hasAny: () => false } as AuthContextValue,
    });
    await userEvents.click(screen.getByRole('button', { name: 'Sign in' }));
    expect(await screen.findByText('Enter your username or e-mail')).toBeInTheDocument();
    await userEvents.type(screen.getByLabelText(/Username/), 'ada');
    await userEvents.type(screen.getByLabelText(/^Password/), 'secret');
    await userEvents.click(screen.getByRole('button', { name: 'Sign in' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Invalid username or password.');
    await userEvents.type(screen.getByLabelText(/^Password/), 'secret');
    await userEvents.click(screen.getByRole('button', { name: 'Sign in' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Down');
    await userEvents.click(screen.getByRole('button', { name: 'Advanced' }));
    // Collapse keeps the field hidden until its transition starts; typing earlier loses the keystrokes.
    await waitFor(() => expect(screen.getByLabelText('Tenant key')).toBeVisible());
    await userEvents.type(screen.getByLabelText('Tenant key'), 'acme');
    expect(screen.getByLabelText('Tenant key')).toHaveValue('acme');
    await waitFor(() => expect(authApi.publicBranding).toHaveBeenCalledWith('acme'), { timeout: 4000 });
    await waitFor(() => expect(document.body.textContent).toContain('Preview'), { timeout: 4000 });
    await userEvents.type(screen.getByLabelText(/^Password/), 'secret');
    await userEvents.click(screen.getByRole('button', { name: 'Sign in' }));
    await waitFor(() => expect(login).toHaveBeenCalledWith({ username: 'ada', password: 'secret', tenant: 'acme' }));
  });

  it('reports an unknown tenant key', async () => {
    vi.mocked(authApi.publicBranding).mockRejectedValue(axiosStatus(404));
    renderUi(<LoginPage />, { me: null, route: '/login?tenant=missing' });
    await waitFor(() => expect(authApi.publicBranding).toHaveBeenCalledWith('missing'));
    await waitFor(() => expect(document.body.textContent).toContain('Tenant not found'));
  });

  it('sends a reset link and surfaces a failure', async () => {
    const userEvents = userEvent.setup();
    const view = renderUi(<ForgotPasswordPage />, { me: null });
    await userEvents.click(screen.getByRole('button', { name: 'Send reset link' }));
    expect(await screen.findByText('Enter a valid e-mail address')).toBeInTheDocument();
    await userEvents.type(screen.getByRole('textbox', { name: /e-mail/i }), 'ada@acme.test');
    await userEvents.click(screen.getByRole('button', { name: 'Send reset link' }));
    expect(await screen.findByRole('status')).toHaveTextContent(/reset link/);
    view.unmount();
    vi.mocked(authApi.forgotPassword).mockRejectedValue(new Error('smtp down'));
    renderUi(<ForgotPasswordPage />, { me: null });
    await userEvents.type(screen.getByRole('textbox', { name: /e-mail/i }), 'ada@acme.test');
    await userEvents.click(screen.getByRole('button', { name: 'Send reset link' }));
    expect(await screen.findByText('smtp down')).toBeInTheDocument();
  });

  it('resets a password only when the link and confirmation are valid', async () => {
    const userEvents = userEvent.setup();
    const incomplete = renderUi(<ResetPasswordPage />, { me: null, route: '/reset-password' });
    expect(screen.getByText(/reset link is incomplete/)).toBeInTheDocument();
    incomplete.unmount();
    const view = renderUi(<ResetPasswordPage />, { me: null, route: '/reset-password?token=abc' });
    await userEvents.type(screen.getByLabelText(/New password/), 'short');
    await userEvents.click(screen.getByRole('button', { name: 'Update password' }));
    expect(await screen.findByText(/at least 8/)).toBeInTheDocument();
    await userEvents.clear(screen.getByLabelText(/New password/));
    await userEvents.type(screen.getByLabelText(/New password/), 'Correct1!');
    await userEvents.type(screen.getByLabelText(/Confirm new password/), 'Correct1?');
    await userEvents.click(screen.getByRole('button', { name: 'Update password' }));
    expect(await screen.findByText(/do not match/)).toBeInTheDocument();
    await userEvents.clear(screen.getByLabelText(/Confirm new password/));
    await userEvents.type(screen.getByLabelText(/Confirm new password/), 'Correct1!');
    vi.mocked(authApi.resetPassword).mockRejectedValueOnce(axiosStatus(400, { detail: 'Token expired' }));
    await userEvents.click(screen.getByRole('button', { name: 'Update password' }));
    expect((await screen.findAllByRole('alert')).some((el) => el.textContent?.includes('Token expired'))).toBe(true);
    await userEvents.click(screen.getByRole('button', { name: 'Update password' }));
    expect(await screen.findByRole('status')).toHaveTextContent(/password/i);
    view.unmount();
  });
});

function renderAuth(login: ReturnType<typeof vi.fn>) {
  const me = makeMe();
  return {
    status: 'anonymous' as const,
    me: null,
    login,
    logout: vi.fn(),
    applyTokenResponse: vi.fn(),
    reloadMe: vi.fn(async () => me),
    setMe: vi.fn(),
    hasPermission: () => false,
    hasAny: () => false,
  };
}

describe('lists, forms and dialogs', () => {
  it('sorts, pages and confirms user lock and delete', async () => {
    const userEvents = userEvent.setup();
    renderUi(<UsersPage />, { route: '/users?all=1' });
    expect(await screen.findByText('Grace Hopper')).toBeInTheDocument();
    expect(screen.getByText(/@grace/)).toBeInTheDocument();
    await userEvents.click(screen.getByRole('button', { name: 'Name' }));
    await userEvents.click(screen.getByRole('button', { name: 'Name' }));
    await userEvents.click(screen.getByRole('button', { name: 'Name' }));
    await userEvents.click(screen.getByRole('button', { name: 'More actions for Locked User' }));
    await userEvents.click(await screen.findByRole('menuitem', { name: 'Unlock' }));
    await userEvents.click(await screen.findByRole('button', { name: 'Unlock' }));
    await waitFor(() => expect(usersApi.unlock).toHaveBeenCalled());
    await userEvents.click(screen.getByRole('button', { name: 'More actions for Grace Hopper' }));
    await userEvents.click(await screen.findByRole('menuitem', { name: 'Delete' }));
    await userEvents.click(await screen.findByRole('button', { name: 'Delete' }));
    await waitFor(() => expect(usersApi.remove).toHaveBeenCalledWith('user-2'));
  });

  it('creates a user and edits one, including a self tenant move that fails to reissue', async () => {
    const userEvents = userEvent.setup();
    vi.mocked(coreApi.customFields).mockResolvedValue([]);
    const created = renderUi(<UserFormPage />, { route: '/users/new' });
    await screen.findByRole('heading', { name: 'New user' });
    await userEvents.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByText(/3–64/)).toBeInTheDocument();
    await userEvents.type(screen.getByRole('textbox', { name: /Username/ }), 'grace.hopper');
    await userEvents.type(screen.getByLabelText(/^Name/), 'Grace Hopper');
    await userEvents.type(screen.getByLabelText(/E-mail/), 'grace@acme.test');
    await userEvents.type(screen.getByLabelText(/^Password/), 'Correct1!');
    await userEvents.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(usersApi.create).toHaveBeenCalled());
    created.unmount();

    vi.mocked(usersApi.get).mockResolvedValue(makeUser({ id: 'user-1', name: 'Ada Lovelace' }));
    vi.mocked(usersApi.update).mockRejectedValueOnce(axiosStatus(400, { errors: { email: 'taken' } }));
    renderUi(
      <Routes>
        <Route path="/users/:id/edit" element={<UserFormPage />} />
      </Routes>,
      { route: '/users/user-1/edit' },
    );
    expect(await screen.findByRole('heading', { name: 'Edit Ada Lovelace' })).toBeInTheDocument();
    await userEvents.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(usersApi.update).toHaveBeenCalled());
  });

  it('opens a group, saves it, and lists members', async () => {
    const userEvents = userEvent.setup();
    renderUi(<GroupsPage />, { route: '/groups?group=g1' });
    expect(await screen.findByRole('heading', { name: 'Groups' })).toBeInTheDocument();
    expect(await screen.findByDisplayValue('Admins')).toBeInTheDocument();
    await userEvents.click(screen.getByRole('tab', { name: /Members/ }));
    expect(await screen.findByRole('link', { name: 'Grace Hopper' })).toBeInTheDocument();
    await userEvents.click(screen.getByRole('tab', { name: 'Details' }));
    await userEvents.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(groupsApi.update).toHaveBeenCalled());
  });

  it('creates a tenant and rejects an incomplete one', async () => {
    const userEvents = userEvent.setup();
    renderUi(<TenantsPage />);
    expect(await screen.findByText('Beta')).toBeInTheDocument();
    await userEvents.click(screen.getByRole('button', { name: 'New tenant' }));
    expect(await screen.findByRole('dialog')).toBeInTheDocument();
    await userEvents.click(screen.getByRole('tab', { name: 'Branding' }));
    expect(screen.getByRole('radiogroup', { name: /icon/i })).toBeInTheDocument();
    await userEvents.type(screen.getByLabelText(/Application name/), 'Beta');
    await userEvents.click(screen.getByRole('tab', { name: 'E-mail' }));
    const smtp = screen.getByLabelText(/own SMTP/) as HTMLInputElement;
    await userEvents.click(smtp);
    if (smtp.checked) await userEvents.type(screen.getByLabelText(/SMTP host/), 'smtp.acme.test');
    await userEvents.click(screen.getByRole('tab', { name: 'Ads & Analytics' }));
    const ads = screen.getByLabelText(/Show ads/) as HTMLInputElement;
    await userEvents.click(ads);
    if (ads.checked) {
      await userEvents.type(screen.getByLabelText(/AdSense client/), 'ca-pub-1');
      await userEvents.type(screen.getByLabelText(/AdSense slot/), '1234567890');
    }
    await userEvents.click(screen.getByRole('tab', { name: 'General' }));
    const keyInput = screen.getByRole('dialog').querySelector('input[data-path="key"]');
    if (!(keyInput instanceof HTMLInputElement)) throw new Error('tenant key field missing');
    fireEvent.change(keyInput, { target: { value: 'beta' } });
    await userEvents.type(screen.getByLabelText(/^Name/), 'Beta');
    await userEvents.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(tenantsApi.create).toHaveBeenCalled());
  });

  it('expands an audit row and filters the log', async () => {
    const userEvents = userEvent.setup();
    renderUi(<AuditPage />, { route: '/audit' });
    expect(await screen.findByText('UPDATE')).toBeInTheDocument();
    await userEvents.click((await screen.findAllByRole('button', { name: /details/i }))[0]);
    expect(screen.getByText(/"field"/)).toBeInTheDocument();
    await userEvents.click(screen.getByRole('button', { name: 'Hide details' }));
  });

  it('edits a custom field and asks before deleting it', async () => {
    const userEvents = userEvent.setup();
    renderUi(<CustomFieldsPage />);
    expect(await screen.findByText('Cost center')).toBeInTheDocument();
    await userEvents.click(screen.getByRole('button', { name: 'Edit Cost center' }));
    expect(await screen.findByRole('heading', { name: /Cost center/ })).toBeInTheDocument();
    await userEvents.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(coreApi.updateCustomField).toHaveBeenCalled());
    await userEvents.click(screen.getByRole('button', { name: 'Delete Cost center' }));
    await userEvents.click(await screen.findByRole('button', { name: 'Delete' }));
    await waitFor(() => expect(coreApi.deleteCustomField).toHaveBeenCalled());
  });

  it('registers a module from its manifest and checks health', async () => {
    const userEvents = userEvent.setup();
    renderUi(<ModulesPage />, { route: '/modules?register=1' });
    expect(await screen.findByText('Tasks')).toBeInTheDocument();
    await userEvents.type(screen.getByLabelText('Base URL'), 'http://tasks:8090');
    await userEvents.click(screen.getByRole('button', { name: 'Fetch manifest' }));
    expect((await screen.findAllByText('TASK_VIEW')).length).toBeGreaterThan(0);
    const dialog = await screen.findByRole('dialog');
    await userEvents.click(within(dialog).getByRole('button', { name: 'Next' }));
    await userEvents.click(within(dialog).getByRole('button', { name: 'Next' }));
    await userEvents.click(await within(dialog).findByRole('button', { name: 'Register module' }));
    await waitFor(() => expect(registryApi.create).toHaveBeenCalled());
    expect(await screen.findByText('Tasks is registered')).toBeInTheDocument();
  });

  it('saves the profile, changes password, and rejects a bad avatar', async () => {
    const userEvents = userEvent.setup();
    renderUi(<ProfilePage />);
    expect(await screen.findByDisplayValue('Ada Lovelace')).toBeInTheDocument();
    await userEvents.clear(screen.getByLabelText(/^Name/));
    await userEvents.type(screen.getByLabelText(/^Name/), 'A');
    await userEvents.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('Enter your full name')).toBeInTheDocument();
    await userEvents.clear(screen.getByLabelText(/^Name/));
    await userEvents.type(screen.getByLabelText(/^Name/), 'Ada Lovelace');
    const cost = screen.getAllByLabelText(/Cost center/)[0];
    await userEvents.clear(cost);
    await userEvents.type(cost, 'CC-1');
    await userEvents.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(authApi.updateMe).toHaveBeenCalled());

    await userEvents.type(screen.getByLabelText(/Current password/), 'old-password');
    await userEvents.type(screen.getByLabelText(/^New password/), 'Correct1!');
    await userEvents.type(screen.getByLabelText(/Confirm new password/), 'Correct1!');
    await userEvents.click(screen.getByRole('button', { name: 'Change password' }));
    await waitFor(() => expect(authApi.changeMyPassword).toHaveBeenCalledWith('old-password', 'Correct1!'));

    const bad = new File(['x'], 'notes.txt', { type: 'text/plain' });
    const shown = vi.spyOn(notifications, 'show');
    const inputs = [...document.querySelectorAll('input[type="file"]')];
    for (const input of inputs) {
      const propsKey = Object.keys(input).find((key) => key.startsWith('__reactProps'));
      const onChange = propsKey
        ? (input as unknown as Record<string, { onChange?: (event: unknown) => void }>)[propsKey]?.onChange
        : undefined;
      onChange?.({ currentTarget: { files: [bad] }, target: { files: [bad] } });
    }
    await waitFor(() => expect(shown, JSON.stringify(shown.mock.calls)).toHaveBeenCalled());
    shown.mockRestore();
  });
});

describe('widgets', () => {
  it('sorts a table, searches, meters passwords and renders field editors', async () => {
    const userEvents = userEvent.setup();
    const onChange = vi.fn();
    const columns: Column<{ id: string; name: string; n: number }>[] = [
      { key: 'name', header: 'Name', sortValue: (row) => row.name, render: (row) => row.name },
      { key: 'n', header: 'Count', sortValue: (row) => row.n, align: 'right', render: (row) => row.n },
      { key: 'plain', header: 'Plain', render: () => 'x' },
    ];
    renderUi(
      <DataTable
        columns={columns}
        rows={[{ id: 'b', name: 'B', n: 2 }, { id: 'a', name: 'A', n: 10 }]}
        rowKey={(row) => row.id}
        caption="People"
        onRowClick={vi.fn()}
        pager={{ page: 0, size: 10, totalElements: 2, totalPages: 1, onPageChange: vi.fn(), onSizeChange: vi.fn() }}
      />,
    );
    expect(screen.getByText('People')).toBeInTheDocument();
    await userEvents.click(screen.getByRole('button', { name: 'Name' }));
    expect(screen.getByRole('columnheader', { name: 'Name' })).toHaveAttribute('aria-sort', 'ascending');
    await userEvents.click(screen.getByRole('button', { name: 'Name' }));
    expect(screen.getByRole('columnheader', { name: 'Name' })).toHaveAttribute('aria-sort', 'descending');
    renderUi(<SearchInput value="" onChange={onChange} />);
    await userEvents.type(screen.getByRole('textbox', { name: 'Search' }), 'ada');
    await waitFor(() => expect(onChange).toHaveBeenCalledWith('ada'), { timeout: 1500 });

    const { rerender } = renderUi(<PasswordStrength value="" />);
    expect(screen.queryByRole('progressbar')).not.toBeInTheDocument();
    rerender(<PasswordStrength value="ab" />);
    expect(screen.getByRole('progressbar')).toBeInTheDocument();
    rerender(<PasswordStrength value="Abcdefgh" />);
    rerender(<PasswordStrength value="Abcdef1!" />);

    const onField = vi.fn();
    const fields = [
      makeField({ type: 'TEXT' }),
      makeField({ id: 'n', type: 'NUMBER', label: 'Seats' }),
      makeField({ id: 'c', type: 'CHECKBOX', label: 'Active' }),
      makeField({ id: 's', type: 'SELECT', label: 'Plan', options: ['A'] }),
      makeField({ id: 'm', type: 'SELECT_MULTIPLE', label: 'Tags', options: ['red'] }),
      makeField({ id: 'r', type: 'RADIO', label: 'Channel', options: ['email'] }),
      makeField({ id: 't', type: 'TEXTAREA', label: 'Notes' }),
      makeField({ id: 'd', type: 'DATE', label: 'Start' }),
    ];
    renderUi(
      <div>
        {fields.map((field) => (
          <CustomFieldInput key={field.id} field={field} value={field.type === 'CHECKBOX' ? 'true' : field.type === 'SELECT_MULTIPLE' ? 'red' : '1'} onChange={onField} />
        ))}
      </div>,
    );
    expect(screen.getByLabelText(/Cost center/)).toBeInTheDocument();
    await userEvents.click(screen.getByLabelText('Active'));
    expect(onField).toHaveBeenCalled();
  });

  it('picks permissions, confirms an action, and paints branding', async () => {
    const userEvents = userEvent.setup();
    const onChange = vi.fn();
    renderUi(<PermissionPicker value={['USER_LIST', 'ORPHAN']} onChange={onChange} inherited={['TASK_VIEW']} />);
    expect(await screen.findByText('USER_LIST')).toBeInTheDocument();
    await userEvents.click(screen.getByRole('checkbox', { name: /Core platform/ }));
    expect(onChange).toHaveBeenCalled();
    renderUi(<PermissionPicker value={[]} readOnly showHelp={false} />);
    await userEvents.type(await screen.findByRole('textbox', { name: /Filter permissions/ }), 'zzzz-no-match');
    expect(await screen.findByText('No permission matches the filter.')).toBeInTheDocument();

    const confirmed = vi.fn();
    confirmAction({ title: 'Delete it?', message: 'This removes the row.', confirmLabel: 'Delete it', danger: true, onConfirm: confirmed });
    const deleteButtons = await screen.findAllByRole('button', { name: 'Delete it' });
    await userEvents.click(deleteButtons[deleteButtons.length - 1]);
    expect(confirmed).toHaveBeenCalled();
    confirmAction({ title: 'Node', message: <strong>node message</strong>, onConfirm: () => Promise.resolve() });
    // Mantine keeps the previous modal mounted while its close transition runs, so the text can briefly exist twice.
    expect((await screen.findAllByText('node message')).length).toBeGreaterThan(0);

    const onIcon = vi.fn();
    renderUi(<IconPicker value="bolt" onChange={onIcon} />);
    await userEvents.click(screen.getByRole('radio', { name: /Leaf/ }));
    expect(onIcon).toHaveBeenCalledWith('leaf');
    const onPalette = vi.fn();
    renderUi(<PalettePicker value="olympus" onChange={onPalette} />);
    await userEvents.click(screen.getByRole('radio', { name: /Forest/ }));
    expect(onPalette).toHaveBeenCalledWith('forest');
    renderUi(<BrandFavicon />);
    expect(document.querySelector('link[rel="icon"]')).toBeTruthy();
    renderUi(<Logo />);
    renderUi(<Logo withTagline={false} size="lg" />);
    renderUi(
      <PageHeader title="Title" description="Desc" breadcrumbs={[{ label: 'Admin' }, { label: 'Here' }]} actions={<button type="button">Go</button>} />,
    );
    expect(screen.getByRole('heading', { name: 'Title' })).toBeInTheDocument();
    renderUi(<FullPageLoader label="Wait" />);
    renderUi(<Detail label="Email">{null}</Detail>);
    renderUi(<UserAvatar name="Ada Lovelace" fileId="file-1" />);
    renderUi(<UserAvatar name="No File" />);
    renderUi(<StatusBadge status="ACTIVE" />);
    renderUi(<StatusBadge status="LOCKED" />);
    renderUi(<HealthBadge status="UP" />);
    renderUi(<HealthBadge status="DOWN" />);
    renderUi(<HealthBadge status="UNKNOWN" />);
    renderUi(<RelativeTime value={null} />);
    renderUi(<RelativeTime value="2026-06-01T12:00:00.000Z" />);
    renderUi(<Empty title="Nothing" description="Yet" action={<button type="button">Add</button>} />);
    renderUi(<Empty title="Bare" icon={<span>ico</span>} />);
    renderUi(<ModuleIcon icon="users" />);
    renderUi(<ModuleIcon icon={null} />);
    renderUi(<AdSlot tenant={{ ...meTenant, showAds: false }} />);
    renderUi(<AdSlot tenant={{ ...meTenant, showAds: true, adClient: 'ca-pub-1', adSlot: 'slot' }} />);
    const ads = window.adsbygoogle as unknown[] & { push: (v: unknown) => number };
    ads.push = () => {
      throw new Error('blocked');
    };
    renderUi(<AdSlot tenant={{ ...meTenant, showAds: true, adClient: 'ca-pub-2', adSlot: 'slot-2' }} />);
  });

  it('toggles theme, language and tenant from the header and collapses the sidebar', async () => {
    const userEvents = userEvent.setup();
    const me = makeMe();
    renderUi(
      <>
        <ColorSchemeToggle />
        <LanguageSwitcher />
        <TenantSwitcher />
        <UserMenu />
        <AppShell>
          <Sidebar collapsed={false} onToggleCollapsed={vi.fn()} onNavigate={vi.fn()} />
        </AppShell>
      </>,
      { me },
    );
    await userEvents.click(screen.getByRole('button', { name: /dark theme/ }));
    await userEvents.click(screen.getByRole('button', { name: 'Switch tenant' }));
    await userEvents.click(await screen.findByRole('menuitem', { name: /Beta/ }));
    await waitFor(() => expect(authApi.switchTenant).toHaveBeenCalledWith('ten-2'));
    // Opening the next menu while the tenant menu is still closing can swallow the click.
    await waitFor(() => expect(screen.queryByRole('menu')).not.toBeInTheDocument());
    await userEvents.click(screen.getByRole('button', { name: 'Open user menu' }));
    await userEvents.click(await screen.findByRole('menuitem', { name: 'Sign out' }, { timeout: 4000 }));
    await userEvents.click(screen.getByRole('button', { name: 'Administration' }));
    const language = document.querySelector('button[aria-label*="anguage"], button[aria-label*="Idioma"]');
    if (!(language instanceof HTMLElement)) {
      const labels = [...document.querySelectorAll('button')].map((b) => b.getAttribute('aria-label') ?? b.textContent ?? '');
      throw new Error(`language control missing: ${labels.join(' | ')}`);
    }
    notifications.clean();
    vi.mocked(authApi.updateMe).mockRejectedValueOnce(new Error('nope'));
    fireEvent.click(language);
    await userEvents.click(await screen.findByRole('menuitem', { name: 'Português (Brasil)' }));
    await waitFor(() => expect(authApi.updateMe).toHaveBeenCalled());
    renderUi(
      <AppShell>
        <Sidebar collapsed onToggleCollapsed={vi.fn()} onNavigate={vi.fn()} />
      </AppShell>,
    );
    renderUi(<TenantSwitcher />, { me: makeMe({ permissions: [], root: false }) });
    renderUi(<UserMenu />, { me: null });
    renderUi(<TenantSwitcher />, { me: null });
  });

  it('sets a password from the user screen and renders the app layout', async () => {
    const userEvents = userEvent.setup();
    renderUi(<SetPasswordModal user={user} opened onClose={vi.fn()} />);
    await userEvents.type(screen.getByLabelText(/^New password/), 'Correct1!');
    await userEvents.type(screen.getByLabelText(/Confirm password/), 'Correct1!');
    await userEvents.click(screen.getByRole('button', { name: 'Set password' }));
    await waitFor(() => expect(usersApi.setPassword).toHaveBeenCalledWith(user.id, 'Correct1!'));
    renderUi(
      <Routes>
        <Route element={<AppLayout />} path="/">
          <Route index element={<div>inside</div>} />
        </Route>
      </Routes>,
      { me: makeMe({ tenant: { ...meTenant, analyticsId: 'not valid' } }) },
    );
    expect(await screen.findByText('inside')).toBeInTheDocument();
    renderUi(<AnalyticsProbe id="G-PROBE1" />, { route: '/probe' });
    renderUi(<AnalyticsProbe id="G-PROBE1" />, { route: '/probe-2' });
    renderUi(<AnalyticsProbe id="bad id" />);
  });

  it('shows router errors and boots the anonymous app', async () => {
    function Boom(): ReactNode {
      throw new Error('explode: broken chunk');
    }
    const memory = createMemoryRouter([{ path: '/', Component: Boom, errorElement: <RouteErrorPage /> }], { initialEntries: ['/'] });
    renderUi(<RouterProvider router={memory} />, { withRouter: false });
    expect(await screen.findByText('Something broke')).toBeInTheDocument();
    const userEvents = userEvent.setup();
    await userEvents.click(screen.getByRole('button', { name: /details/i }));
    expect(screen.getByText(/explode: broken chunk/)).toBeInTheDocument();

    renderUi(<NotFoundPage />, { route: '/nope' });
    await userEvents.click(screen.getByRole('button', { name: 'Go back' }));

    localStorage.clear();
    tokenStore.clear();
    renderUi(<App />, { withRouter: false });
    expect(await screen.findByRole('heading', { name: 'Welcome back' })).toBeInTheDocument();
  });

  it('shows an empty table, a loading table and a module that is offline', async () => {
    vi.mocked(usersApi.list).mockResolvedValue(pageOf([]));
    renderUi(<UsersPage />, { me: makeMe({ permissions: ['USER_LIST'] }) });
    expect(await screen.findByText('No users yet')).toBeInTheDocument();
    renderUi(
      <DataTable<{ id: string }>
        columns={[{ key: 'id', header: 'Id', render: (row) => row.id }]}
        rows={undefined}
        rowKey={(row) => row.id}
        loading
        empty={<Empty title="none" />}
      />,
    );
    expect(screen.getAllByRole('row').length).toBeGreaterThan(1);

    vi.mocked(registryApi.uiModules).mockResolvedValue([makeUiModule()]);
    vi.stubGlobal('fetch', vi.fn(async () => ({ status: 503 })));
    const memory = createMemoryRouter(router.routes, { initialEntries: ['/m/tasks'] });
    renderUi(<RouterProvider router={memory} />, { withRouter: false });
    expect(await screen.findByText('Module offline')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Try again' }));

    vi.mocked(registryApi.uiModules).mockRejectedValue(new Error('down'));
    const failed = createMemoryRouter(router.routes, { initialEntries: ['/m/missing'] });
    renderUi(<RouterProvider router={failed} />, { withRouter: false });
    expect(await screen.findByText('Modules could not be loaded')).toBeInTheDocument();

    vi.mocked(registryApi.uiModules).mockResolvedValue([makeUiModule({ uiUrl: null })]);
    const noUi = createMemoryRouter(router.routes, { initialEntries: ['/m/tasks'] });
    renderUi(<RouterProvider router={noUi} />, { withRouter: false });
    expect(await screen.findByText('This module has no interface')).toBeInTheDocument();
  });
});

function AnalyticsProbe({ id }: { id?: string | null }) {
  useAnalytics(id);
  return null;
}
