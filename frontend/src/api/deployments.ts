import { api } from './client';
import type {
  DeployerStatus,
  DeploymentLogs,
  GitDeployPayload,
  Module,
  ModuleDeployment,
  UpdateDeployPayload,
} from './types';

export const deploymentsApi = {
  status: () => api.get<DeployerStatus>('/registry/deployments/status').then((r) => r.data),
  list: () => api.get<ModuleDeployment[]>('/registry/deployments').then((r) => r.data),
  get: (slug: string) => api.get<ModuleDeployment>(`/registry/deployments/${encodeURIComponent(slug)}`).then((r) => r.data),
  deployGit: (payload: GitDeployPayload) =>
    api.post<ModuleDeployment>('/registry/deployments/git', payload, { timeout: 60_000 }).then((r) => r.data),
  deployZip: (slug: string, file: File, opts?: { githubToken?: string; baseUrl?: string }) => {
    const form = new FormData();
    form.append('slug', slug);
    form.append('file', file);
    if (opts?.githubToken) form.append('githubToken', opts.githubToken);
    if (opts?.baseUrl) form.append('baseUrl', opts.baseUrl);
    return api
      .post<ModuleDeployment>('/registry/deployments/zip', form, { timeout: 300_000 })
      .then((r) => r.data);
  },
  updateGit: (slug: string, payload?: UpdateDeployPayload) =>
    api
      .post<ModuleDeployment>(`/registry/deployments/${encodeURIComponent(slug)}/update`, payload ?? {}, { timeout: 60_000 })
      .then((r) => r.data),
  start: (slug: string) =>
    api
      .post<ModuleDeployment>(`/registry/deployments/${encodeURIComponent(slug)}/start`, null, { timeout: 120_000 })
      .then((r) => r.data),
  stop: (slug: string) =>
    api
      .post<ModuleDeployment>(`/registry/deployments/${encodeURIComponent(slug)}/stop`, null, { timeout: 120_000 })
      .then((r) => r.data),
  uninstall: (slug: string, opts: { purgeData: boolean; confirm?: string; unregister?: boolean }) =>
    api
      .delete(`/registry/deployments/${encodeURIComponent(slug)}`, {
        params: {
          purgeData: opts.purgeData,
          ...(opts.confirm ? { confirm: opts.confirm } : {}),
          unregister: opts.unregister ?? true,
        },
        timeout: 180_000,
      })
      .then(() => undefined),
  logs: (slug: string, source: 'job' | 'runtime' = 'job', tail = 300) =>
    api
      .get<DeploymentLogs>(`/registry/deployments/${encodeURIComponent(slug)}/logs`, { params: { source, tail } })
      .then((r) => r.data),
  syncRegister: (slug: string) =>
    api
      .post<Module>(`/registry/deployments/${encodeURIComponent(slug)}/sync-register`, null, { timeout: 60_000 })
      .then((r) => r.data),
};
