import { api, AUTH_SESSION_BASE } from './client';
import type {
  AccessibleTenant,
  Branding,
  CreateUserRequest,
  Group,
  GroupRequest,
  LoginRequest,
  Me,
  Page,
  PageParams,
  Tenant,
  TenantRequest,
  TokenResponse,
  UpdateMeRequest,
  UpdateUserRequest,
  User,
} from './types';

export interface UserListParams extends PageParams {
  allTenants?: boolean;
}

const S = AUTH_SESSION_BASE;

export const authApi = {
  login: (body: LoginRequest) => api.post<TokenResponse>(`${S}/login`, body).then((r) => r.data),
  logout: (refreshToken: string) => api.post<void>(`${S}/logout`, { refreshToken }),
  forgotPassword: (email: string) => api.post<void>(`${S}/password/forgot`, { email }),
  resetPassword: (token: string, newPassword: string) =>
    api.post<void>(`${S}/password/reset`, { token, newPassword }),
  switchTenant: (tenantId: string) =>
    api.post<TokenResponse>(`${S}/switch-tenant`, { tenantId }).then((r) => r.data),
  /** New session in the caller's home tenant (right after moving themselves to another tenant). */
  reissueSession: () => api.post<TokenResponse>(`${S}/session/reissue`).then((r) => r.data),
  /** Public: branding of the tenant `key` (404 if unknown/locked), or of the default tenant without a key. */
  publicBranding: (key?: string) =>
    api
      .get<Branding>('/auth/tenants/public/branding', { params: key ? { tenant: key } : undefined })
      .then((r) => r.data),

  me: () => api.get<Me>('/auth/me').then((r) => r.data),
  /** Tenants the caller may switch to (authorized + inherited from masters, effectively active), in tree order. */
  myTenants: () => api.get<AccessibleTenant[]>('/auth/me/tenants').then((r) => r.data),
  updateMe: (body: UpdateMeRequest) => api.put<Me>('/auth/me', body).then((r) => r.data),
  changeMyPassword: (currentPassword: string, newPassword: string) =>
    api.post<void>('/auth/me/password', { currentPassword, newPassword }),
};

export const usersApi = {
  list: (params: UserListParams) => api.get<Page<User>>('/auth/users', { params }).then((r) => r.data),
  get: (id: string) => api.get<User>(`/auth/users/${id}`).then((r) => r.data),
  create: (body: CreateUserRequest) => api.post<User>('/auth/users', body).then((r) => r.data),
  update: (id: string, body: UpdateUserRequest) => api.put<User>(`/auth/users/${id}`, body).then((r) => r.data),
  setPassword: (id: string, newPassword: string) => api.put<void>(`/auth/users/${id}/password`, { newPassword }),
  lock: (id: string) => api.patch<User>(`/auth/users/${id}/lock`).then((r) => r.data),
  unlock: (id: string) => api.patch<User>(`/auth/users/${id}/unlock`).then((r) => r.data),
  remove: (id: string) => api.delete<void>(`/auth/users/${id}`),
};

export const groupsApi = {
  list: (params: PageParams) => api.get<Page<Group>>('/auth/groups', { params }).then((r) => r.data),
  all: () => api.get<Group[]>('/auth/groups/all').then((r) => r.data),
  get: (id: string) => api.get<Group>(`/auth/groups/${id}`).then((r) => r.data),
  members: (id: string) => api.get<User[]>(`/auth/groups/${id}/members`).then((r) => r.data),
  create: (body: GroupRequest) => api.post<Group>('/auth/groups', body).then((r) => r.data),
  update: (id: string, body: GroupRequest) => api.put<Group>(`/auth/groups/${id}`, body).then((r) => r.data),
  lock: (id: string) => api.patch<Group>(`/auth/groups/${id}/lock`).then((r) => r.data),
  unlock: (id: string) => api.patch<Group>(`/auth/groups/${id}/unlock`).then((r) => r.data),
  remove: (id: string) => api.delete<void>(`/auth/groups/${id}`),
};

export const tenantsApi = {
  list: (params: PageParams) => api.get<Page<Tenant>>('/auth/tenants', { params }).then((r) => r.data),
  all: () => api.get<Tenant[]>('/auth/tenants/all').then((r) => r.data),
  get: (id: string) => api.get<Tenant>(`/auth/tenants/${id}`).then((r) => r.data),
  create: (body: TenantRequest) => api.post<Tenant>('/auth/tenants', body).then((r) => r.data),
  update: (id: string, body: TenantRequest) => api.put<Tenant>(`/auth/tenants/${id}`, body).then((r) => r.data),
  lock: (id: string) => api.patch<Tenant>(`/auth/tenants/${id}/lock`).then((r) => r.data),
  unlock: (id: string) => api.patch<Tenant>(`/auth/tenants/${id}/unlock`).then((r) => r.data),
  remove: (id: string) => api.delete<void>(`/auth/tenants/${id}`),
};
