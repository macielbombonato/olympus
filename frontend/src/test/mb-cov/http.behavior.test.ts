import { beforeEach, describe, expect, it, vi } from 'vitest';

const { api } = vi.hoisted(() => ({
  api: {
    get: vi.fn(),
    post: vi.fn(),
    put: vi.fn(),
    patch: vi.fn(),
    delete: vi.fn(),
  },
}));

vi.mock('../../api/client', () => ({ api, AUTH_SESSION_BASE: '/auth/auth' }));

const { authApi, groupsApi, tenantsApi, usersApi } = await import('../../api/auth');
const { coreApi } = await import('../../api/core');
const { registryApi } = await import('../../api/registry');

describe('HTTP API wrappers', () => {
  beforeEach(() => {
    for (const fn of Object.values(api)) fn.mockReset().mockResolvedValue({ data: { id: '1', name: 'saved' } });
  });

  it('maps auth session calls, including optional tenant branding', async () => {
    await expect(authApi.login({ username: 'ada', password: 'secret', tenant: 'acme' })).resolves.toMatchObject({ id: '1' });
    expect(api.post).toHaveBeenCalledWith('/auth/auth/login', { username: 'ada', password: 'secret', tenant: 'acme' });
    await authApi.logout('refresh');
    expect(api.post).toHaveBeenCalledWith('/auth/auth/logout', { refreshToken: 'refresh' });
    await authApi.forgotPassword('ada@acme.test');
    expect(api.post).toHaveBeenCalledWith('/auth/auth/password/forgot', { email: 'ada@acme.test' });
    await authApi.resetPassword('tok', 'new-password');
    expect(api.post).toHaveBeenCalledWith('/auth/auth/password/reset', { token: 'tok', newPassword: 'new-password' });
    await authApi.switchTenant('ten-2');
    expect(api.post).toHaveBeenCalledWith('/auth/auth/switch-tenant', { tenantId: 'ten-2' });
    await authApi.reissueSession();
    expect(api.post).toHaveBeenCalledWith('/auth/auth/session/reissue');
    await authApi.myTenants();
    expect(api.get).toHaveBeenCalledWith('/auth/me/tenants');
    await authApi.publicBranding('acme');
    expect(api.get).toHaveBeenCalledWith('/auth/tenants/public/branding', { params: { tenant: 'acme' } });
    await authApi.publicBranding();
    expect(api.get).toHaveBeenCalledWith('/auth/tenants/public/branding', { params: undefined });
    await authApi.me();
    await authApi.updateMe({ name: 'Ada', email: 'ada@acme.test' });
    expect(api.put).toHaveBeenCalledWith('/auth/me', { name: 'Ada', email: 'ada@acme.test' });
    await authApi.changeMyPassword('old', 'new');
    expect(api.post).toHaveBeenCalledWith('/auth/me/password', { currentPassword: 'old', newPassword: 'new' });
  });

  it('maps user, group and tenant resources', async () => {
    const params = { page: 0, size: 20, q: 'a', allTenants: true };
    await usersApi.list(params);
    expect(api.get).toHaveBeenCalledWith('/auth/users', { params });
    await usersApi.get('u1');
    await usersApi.create({ username: 'ada', name: 'Ada', email: 'a@b.c', password: 'x', groupIds: [], permissions: [] });
    await usersApi.update('u1', { name: 'Ada', email: 'a@b.c', groupIds: [], permissions: [] });
    await usersApi.setPassword('u1', 'secret');
    expect(api.put).toHaveBeenCalledWith('/auth/users/u1/password', { newPassword: 'secret' });
    await usersApi.lock('u1');
    await usersApi.unlock('u1');
    await usersApi.remove('u1');
    expect(api.delete).toHaveBeenCalledWith('/auth/users/u1');

    await groupsApi.list({ page: 0 });
    await groupsApi.all();
    expect(api.get).toHaveBeenCalledWith('/auth/groups/all');
    await groupsApi.get('g1');
    await groupsApi.members('g1');
    await groupsApi.create({ name: 'Ops', permissions: [] });
    await groupsApi.update('g1', { name: 'Ops', permissions: ['USER_LIST'] });
    await groupsApi.lock('g1');
    await groupsApi.unlock('g1');
    await groupsApi.remove('g1');

    await tenantsApi.list({ page: 1 });
    await tenantsApi.all();
    await tenantsApi.get('t1');
    const body = { key: 'acme', name: 'Acme', appName: 'A', paletteId: 'olympus', iconId: 'olympus', status: 'ACTIVE' as const, showAds: false, adClient: null, adSlot: null, analyticsId: null, sendAuthEmail: true, emailUseTenantConfig: false, emailFrom: null, smtpHost: null, smtpPort: null, smtpUsername: null, smtpTls: true, parentTenantId: null };
    await tenantsApi.create(body);
    await tenantsApi.update('t1', body);
    await tenantsApi.lock('t1');
    await tenantsApi.unlock('t1');
    await tenantsApi.remove('t1');
    expect(api.delete).toHaveBeenCalledWith('/auth/tenants/t1');
  });

  it('maps core files, custom fields and the registry', async () => {
    await coreApi.audit({ page: 0, entity: 'User' });
    expect(api.get).toHaveBeenCalledWith('/core/audit', { params: { page: 0, entity: 'User' } });
    const file = new File(['png'], 'a.png', { type: 'image/png' });
    await coreApi.uploadFile(file, 'user', 'u1', true);
    const form = api.post.mock.calls.at(-1)?.[1] as FormData;
    expect(form.get('entity')).toBe('user');
    expect(form.get('entityId')).toBe('u1');
    expect(form.get('publicRead')).toBe('true');
    await coreApi.uploadFile(file, 'user', 'u1');
    expect((api.post.mock.calls.at(-1)?.[1] as FormData).get('publicRead')).toBe('false');

    const field = { name: 'costCenter', label: 'Cost', type: 'TEXT' as const, defaultValue: null, required: false, sortOrder: 1, options: [] };
    await coreApi.customFields();
    await coreApi.createCustomField(field);
    await coreApi.updateCustomField('cf', field);
    await coreApi.deleteCustomField('cf');
    await coreApi.customFieldValues('u1');
    await coreApi.saveCustomFieldValues('u1', [{ fieldId: 'cf', value: '100' }]);
    expect(api.put).toHaveBeenCalledWith('/core/custom-fields/values/u1', [{ fieldId: 'cf', value: '100' }]);

    const moduleBody = { key: 'tasks', name: 'Tasks', baseUrl: 'http://tasks', routePrefix: 'tasks' };
    await registryApi.modules();
    await registryApi.module('m1');
    await registryApi.previewManifest('http://tasks');
    expect(api.post).toHaveBeenCalledWith('/registry/modules/manifest-preview', { baseUrl: 'http://tasks' });
    await registryApi.create(moduleBody);
    await registryApi.update('m1', moduleBody);
    await registryApi.enable('m1');
    await registryApi.disable('m1');
    await registryApi.refreshManifest('m1');
    await registryApi.healthCheck('m1');
    await registryApi.remove('m1');
    await registryApi.permissions();
    await registryApi.uiModules();
    expect(api.get).toHaveBeenCalledWith('/registry/ui/modules');
    expect(api.delete).toHaveBeenCalledWith('/registry/modules/m1');
  });
});
