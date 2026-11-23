import { api } from './client';

export const RESTORE_CONFIRMATION = 'RESTORE';

export const BACKUP_JOB_TYPES = ['EXPORT', 'VALIDATE', 'RESTORE'] as const;
export type BackupJobType = (typeof BACKUP_JOB_TYPES)[number];

export const BACKUP_JOB_STATUSES = ['QUEUED', 'RUNNING', 'SUCCEEDED', 'FAILED'] as const;
export type BackupJobStatus = (typeof BACKUP_JOB_STATUSES)[number];

export const BACKUP_STEP_KEYS = [
  'PREPARE',
  'AUTH',
  'REGISTRY',
  'CORE',
  'FILES',
  'MODULES',
  'FINALIZE',
  'EXTRACT',
  'VERIFY',
  'VALIDATE',
  'RESTORE_AUTH',
  'RESTORE_REGISTRY',
  'RESTORE_CORE',
  'RESTORE_FILES',
  'RESTORE_MODULES',
  'REFRESH',
  'HEALTH',
] as const;
export type BackupStepKey = (typeof BACKUP_STEP_KEYS)[number];

export type BackupStepStatus = 'PENDING' | 'RUNNING' | 'DONE' | 'WARNING' | 'FAILED' | 'SKIPPED';

export const BACKUP_ERROR_CODES = [
  'WRONG_PASSWORD',
  'PASSWORD_REQUIRED',
  'CORRUPTED',
  'CHECKSUM_MISMATCH',
  'UNSUPPORTED_FORMAT',
  'SCHEMA_TOO_NEW',
  'UNSAFE_ENTRY',
  'TOO_LARGE',
  'SERVICE_UNAVAILABLE',
  'STORAGE_UNAVAILABLE',
  'INVALID_DUMP',
  'BUSY',
  'INTERNAL',
] as const;
export type BackupErrorCode = (typeof BACKUP_ERROR_CODES)[number];

export type ComponentKind = 'SERVICE' | 'FILES' | 'MODULE';
export type ComponentStatus = 'INCLUDED' | 'VALID' | 'RESTORED' | 'SKIPPED' | 'FAILED';

export interface BackupStep {
  key: BackupStepKey;
  status: BackupStepStatus;
  detail?: string | null;
}

export interface BackupTableReport {
  name: string;
  rows: number;
  skippedColumns?: string[];
}

export interface BackupComponent {
  /** 'auth' | 'registry' | 'core' | 'files' | 'module:<key>' */
  name: string;
  kind: ComponentKind;
  status: ComponentStatus;
  schemaVersion?: string | null;
  targetSchemaVersion?: string | null;
  tables?: BackupTableReport[];
  rows?: number | null;
  files?: number | null;
  bytes?: number | null;
  detail?: string | null;
}

export interface ModuleSkip {
  key: string;
  name?: string | null;
  reason: string;
}

export interface BackupReport {
  formatVersion: number;
  backupCreatedAt?: string | null;
  platformVersion?: string | null;
  encrypted: boolean;
  components: BackupComponent[];
  warnings: string[];
  modulesWithoutBackup: ModuleSkip[];
  sessionInvalidated: boolean;
}

export interface BackupJob {
  id: string;
  type: BackupJobType;
  status: BackupJobStatus;
  createdAt: string;
  startedAt?: string | null;
  finishedAt?: string | null;
  requestedBy?: string | null;
  /** 0..100 */
  progress: number;
  currentStep?: BackupStepKey | null;
  steps: BackupStep[];
  error?: string | null;
  errorCode?: BackupErrorCode | null;
  backupId?: string | null;
  report?: BackupReport | null;
}

export interface BackupFile {
  id: string;
  fileName: string;
  sizeBytes: number;
  createdAt: string;
  createdBy?: string | null;
  encrypted: boolean;
  platformVersion?: string | null;
  formatVersion: number;
  includesFiles: boolean;
  modulesIncluded: string[];
  modulesSkipped: ModuleSkip[];
  warnings: string[];
}

export interface BackupModuleInfo {
  key: string;
  name: string;
  enabled: boolean;
  healthStatus: string;
  backupSupported: boolean;
  reason?: string | null;
}

export interface BackupOverview {
  maxUploadBytes: number;
  retentionCount: number;
  retentionDays: number;
  minPasswordLength: number;
  busy: boolean;
  modules: BackupModuleInfo[];
  modulesError?: string | null;
  /** Set while the server's backup directory is unusable: backup/restore is disabled until it is fixed. */
  storageError?: string | null;
}

export interface BackupUpload {
  uploadId: string;
  fileName: string;
  sizeBytes: number;
  encrypted: boolean;
  uploadedAt: string;
}

export interface DownloadTicket {
  url: string;
  expiresAt: string;
}

export interface CreateBackupRequest {
  password?: string;
  includeFiles: boolean;
  includeModules: boolean;
}

export type RestoreSource = 'UPLOAD' | 'STORED';

export interface RestoreRequest {
  source: RestoreSource;
  /** uploadId or stored backup id */
  id: string;
  password?: string;
  dryRun: boolean;
  confirmation?: string;
}

export const backupApi = {
  overview: () => api.get<BackupOverview>('/core/backups/overview').then((r) => r.data),
  list: () => api.get<BackupFile[]>('/core/backups').then((r) => r.data),
  create: (body: CreateBackupRequest) => api.post<BackupJob>('/core/backups', body).then((r) => r.data),
  downloadTicket: (id: string) =>
    api.post<DownloadTicket>(`/core/backups/${id}/download-ticket`).then((r) => r.data),
  remove: (id: string) => api.delete<void>(`/core/backups/${id}`),
  upload: (file: File, onProgress?: (percent: number) => void) =>
    api
      .post<BackupUpload>('/core/backups/uploads', file, {
        headers: {
          'Content-Type': 'application/octet-stream',
          'X-Backup-File-Name': encodeURIComponent(file.name),
        },
        timeout: 0,
        onUploadProgress: (e) => {
          if (!onProgress) return;
          const fraction = e.progress ?? (e.total ? e.loaded / e.total : 0);
          onProgress(Math.min(100, Math.round(fraction * 100)));
        },
      })
      .then((r) => r.data),
  removeUpload: (uploadId: string) => api.delete<void>(`/core/backups/uploads/${uploadId}`),
  restore: (body: RestoreRequest) => api.post<BackupJob>('/core/backups/restore', body).then((r) => r.data),
  jobs: () => api.get<BackupJob[]>('/core/backups/jobs').then((r) => r.data),
  job: (id: string) => api.get<BackupJob>(`/core/backups/jobs/${id}`).then((r) => r.data),
};
