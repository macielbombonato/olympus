import { api } from './client';
import type { Manifest, Module, ModuleRequest, PermissionDef, UiModule } from './types';

export const registryApi = {
  modules: () => api.get<Module[]>('/registry/modules').then((r) => r.data),
  module: (id: string) => api.get<Module>(`/registry/modules/${id}`).then((r) => r.data),
  previewManifest: (baseUrl: string) =>
    api.post<Manifest>('/registry/modules/manifest-preview', { baseUrl }).then((r) => r.data),
  create: (body: ModuleRequest) => api.post<Module>('/registry/modules', body).then((r) => r.data),
  update: (id: string, body: ModuleRequest) => api.put<Module>(`/registry/modules/${id}`, body).then((r) => r.data),
  enable: (id: string) => api.patch<Module>(`/registry/modules/${id}/enable`).then((r) => r.data),
  disable: (id: string) => api.patch<Module>(`/registry/modules/${id}/disable`).then((r) => r.data),
  refreshManifest: (id: string) =>
    api.post<Module>(`/registry/modules/${id}/refresh-manifest`).then((r) => r.data),
  healthCheck: (id: string) => api.post<Module>(`/registry/modules/${id}/health-check`).then((r) => r.data),
  remove: (id: string) => api.delete<void>(`/registry/modules/${id}`),
  permissions: () => api.get<PermissionDef[]>('/registry/permissions').then((r) => r.data),
  uiModules: () => api.get<UiModule[]>('/registry/ui/modules').then((r) => r.data),
};
