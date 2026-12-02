import { beforeEach, describe, expect, it, vi } from 'vitest';
import { api } from './client';
import { ssoApi } from './sso';
import type { SsoProviderRequest } from './types';

vi.mock('./client', async () => (await import('../test/mb-cov/apiMock')).clientModule);

const body = { key: 'google' } as SsoProviderRequest;

describe('ssoApi', () => {
  beforeEach(() => vi.clearAllMocks());

  it('reads the public providers with or without a tenant', async () => {
    await ssoApi.publicProviders('acme');
    await ssoApi.publicProviders();
    expect(api.get).toHaveBeenNthCalledWith(1, '/auth/sso/public/providers', { params: { tenant: 'acme' } });
    expect(api.get).toHaveBeenNthCalledWith(2, '/auth/sso/public/providers', { params: undefined });
  });

  it('exchanges the ticket cookie and manages providers', async () => {
    await ssoApi.session();
    await ssoApi.list();
    await ssoApi.create(body);
    await ssoApi.update('p1', body);
    await ssoApi.remove('p1');
    expect(api.post).toHaveBeenCalledWith('/auth/sso/session');
    expect(api.get).toHaveBeenCalledWith('/auth/sso/providers');
    expect(api.post).toHaveBeenCalledWith('/auth/sso/providers', body);
    expect(api.put).toHaveBeenCalledWith('/auth/sso/providers/p1', body);
    expect(api.delete).toHaveBeenCalledWith('/auth/sso/providers/p1');
  });
});
