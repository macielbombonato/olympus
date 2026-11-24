import { vi } from 'vitest';

function method() {
  return vi.fn(async () => ({ data: { id: '1' } }));
}

export const api = {
  get: method(),
  post: method(),
  put: method(),
  patch: method(),
  delete: method(),
  request: vi.fn(async (config: unknown) => config),
};

export const authApi = {
  login: vi.fn(),
  logout: vi.fn(),
  forgotPassword: vi.fn(),
  resetPassword: vi.fn(),
  switchTenant: vi.fn(),
  reissueSession: vi.fn(),
  publicBranding: vi.fn(),
  me: vi.fn(),
  myTenants: vi.fn(),
  updateMe: vi.fn(),
  changeMyPassword: vi.fn(),
};

export const usersApi = {
  list: vi.fn(),
  get: vi.fn(),
  create: vi.fn(),
  update: vi.fn(),
  setPassword: vi.fn(),
  lock: vi.fn(),
  unlock: vi.fn(),
  remove: vi.fn(),
};

export const groupsApi = {
  list: vi.fn(),
  all: vi.fn(),
  get: vi.fn(),
  members: vi.fn(),
  create: vi.fn(),
  update: vi.fn(),
  lock: vi.fn(),
  unlock: vi.fn(),
  remove: vi.fn(),
};

export const tenantsApi = {
  list: vi.fn(),
  all: vi.fn(),
  get: vi.fn(),
  create: vi.fn(),
  update: vi.fn(),
  lock: vi.fn(),
  unlock: vi.fn(),
  remove: vi.fn(),
};

export const coreApi = {
  audit: vi.fn(),
  uploadFile: vi.fn(),
  customFields: vi.fn(),
  createCustomField: vi.fn(),
  updateCustomField: vi.fn(),
  deleteCustomField: vi.fn(),
  customFieldValues: vi.fn(),
  saveCustomFieldValues: vi.fn(),
};

export const registryApi = {
  modules: vi.fn(),
  module: vi.fn(),
  previewManifest: vi.fn(),
  create: vi.fn(),
  update: vi.fn(),
  enable: vi.fn(),
  disable: vi.fn(),
  refreshManifest: vi.fn(),
  healthCheck: vi.fn(),
  remove: vi.fn(),
  permissions: vi.fn(),
  uiModules: vi.fn(),
};

export const refreshSession = vi.fn();
export const onTokensRefreshed = vi.fn(() => () => {});
export const setSessionExpiredHandler = vi.fn();
export const getFreshAccessToken = vi.fn(async () => 'access-token');

export const clientModule = {
  api,
  AUTH_SESSION_BASE: '/auth/auth',
  refreshSession,
  onTokensRefreshed,
  setSessionExpiredHandler,
  getFreshAccessToken,
};
