import { QueryClient } from '@tanstack/react-query';
import { getStatus } from './errors';

export const queryClient = new QueryClient({
  defaultOptions: {
    queries: {
      staleTime: 30_000,
      refetchOnWindowFocus: false,
      retry: (failureCount, error) => {
        const status = getStatus(error);
        if (status && status >= 400 && status < 500) return false;
        return failureCount < 2;
      },
    },
  },
});

export const qk = {
  me: ['me'] as const,
  uiModules: ['registry', 'ui-modules'] as const,
  modules: ['registry', 'modules'] as const,
  deployerStatus: ['registry', 'deployments', 'status'] as const,
  deployments: ['registry', 'deployments'] as const,
  deploymentLogs: (slug: string, source: 'job' | 'runtime') => ['registry', 'deployments', slug, 'logs', source] as const,
  permissions: ['registry', 'permissions'] as const,
  users: (params: unknown) => ['users', params] as const,
  user: (id: string) => ['users', 'detail', id] as const,
  groups: (params: unknown) => ['groups', params] as const,
  groupsAll: ['groups', 'all'] as const,
  group: (id: string) => ['groups', 'detail', id] as const,
  groupMembers: (id: string) => ['groups', 'members', id] as const,
  tenants: (params: unknown) => ['tenants', params] as const,
  tenantsAll: ['tenants', 'all'] as const,
  /** Under 'tenants' so every tenant mutation (which invalidates ['tenants']) refreshes the switcher too. */
  myTenants: ['tenants', 'mine'] as const,
  audit: (params: unknown) => ['audit', params] as const,
  publicBranding: (tenantKey: string) => ['public-branding', tenantKey] as const,
  customFields: ['custom-fields'] as const,
  ssoProviders: ['sso', 'providers'] as const,
  publicSso: (tenantKey: string) => ['public-sso', tenantKey] as const,
  backupOverview: ['backup', 'overview'] as const,
  backups: ['backup', 'files'] as const,
  backupJobs: ['backup', 'jobs'] as const,
  backupJob: (id: string) => ['backup', 'jobs', id] as const,
  customFieldValues: (userId: string) => ['custom-fields', 'values', userId] as const,
};
