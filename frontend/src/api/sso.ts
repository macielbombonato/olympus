import { api } from './client';
import type { PublicSsoProvider, SsoProvider, SsoProviderRequest, TokenResponse } from './types';

/** The gateway strips `/api/auth`; the auth service maps SSO under `/sso/...`. */
export const SSO_BASE = '/auth/sso';

export const ssoApi = {
  /** Public: enabled providers for the login page (global ones + the tenant's own when `tenant` is given). */
  publicProviders: (tenant?: string) =>
    api
      .get<PublicSsoProvider[]>(`${SSO_BASE}/public/providers`, { params: tenant ? { tenant } : undefined })
      .then((r) => r.data),
  /** Public: exchanges the one-shot HttpOnly ticket cookie set by the callback for a regular session. */
  session: () => api.post<TokenResponse>(`${SSO_BASE}/session`).then((r) => r.data),

  list: () => api.get<SsoProvider[]>(`${SSO_BASE}/providers`).then((r) => r.data),
  create: (body: SsoProviderRequest) => api.post<SsoProvider>(`${SSO_BASE}/providers`, body).then((r) => r.data),
  update: (id: string, body: SsoProviderRequest) =>
    api.put<SsoProvider>(`${SSO_BASE}/providers/${id}`, body).then((r) => r.data),
  remove: (id: string) => api.delete<void>(`${SSO_BASE}/providers/${id}`),
};
