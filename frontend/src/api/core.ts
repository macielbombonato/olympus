import { api } from './client';
import type {
  AuditEvent,
  Branding,
  BrandingRequest,
  AuditParams,
  CustomField,
  CustomFieldRequest,
  CustomFieldValue,
  FileMeta,
  Page,
} from './types';

export const coreApi = {
  audit: (params: AuditParams) => api.get<Page<AuditEvent>>('/core/audit', { params }).then((r) => r.data),

  /** Public (no token required): name + palette id, so the login page can be branded. */
  branding: () => api.get<Branding>('/core/branding').then((r) => r.data),
  updateBranding: (body: BrandingRequest) => api.put<Branding>('/core/branding', body).then((r) => r.data),

  uploadFile: (file: File, entity: string, entityId: string, publicRead = false) => {
    const form = new FormData();
    form.append('file', file);
    form.append('entity', entity);
    form.append('entityId', entityId);
    form.append('publicRead', String(publicRead));
    return api.post<FileMeta>('/core/files', form).then((r) => r.data);
  },

  customFields: () => api.get<CustomField[]>('/core/custom-fields').then((r) => r.data),
  createCustomField: (body: CustomFieldRequest) =>
    api.post<CustomField>('/core/custom-fields', body).then((r) => r.data),
  updateCustomField: (id: string, body: CustomFieldRequest) =>
    api.put<CustomField>(`/core/custom-fields/${id}`, body).then((r) => r.data),
  deleteCustomField: (id: string) => api.delete<void>(`/core/custom-fields/${id}`),
  customFieldValues: (userId: string) =>
    api.get<CustomFieldValue[]>(`/core/custom-fields/values/${userId}`).then((r) => r.data),
  saveCustomFieldValues: (userId: string, values: CustomFieldValue[]) =>
    api.put<void>(`/core/custom-fields/values/${userId}`, values),
};

/** Public URL of a stored file (works in <img> when the file is `publicRead`). */
export function fileContentUrl(fileId: string | null | undefined): string | undefined {
  return fileId ? `/api/core/files/${fileId}/content` : undefined;
}
