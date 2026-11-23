import type { TFunction } from 'i18next';
import { getErrorMessage, getStatus } from '../../api/errors';
import type {
  BackupErrorCode,
  BackupJob,
  BackupJobStatus,
  BackupStepStatus,
  ComponentStatus,
  RestoreSource,
} from '../../api/backup';

const BYTE_UNITS = ['B', 'KB', 'MB', 'GB', 'TB'] as const;

export function formatBytes(bytes: number | null | undefined): string {
  if (bytes == null || !Number.isFinite(bytes) || bytes <= 0) return '0 B';
  const exponent = Math.min(Math.floor(Math.log(bytes) / Math.log(1024)), BYTE_UNITS.length - 1);
  const value = bytes / 1024 ** exponent;
  const rounded = exponent === 0 ? Math.round(value) : Number(value.toFixed(value < 10 ? 1 : 0));
  return `${rounded} ${BYTE_UNITS[exponent]}`;
}

export function isJobActive(job: Pick<BackupJob, 'status'> | null | undefined): boolean {
  return job?.status === 'QUEUED' || job?.status === 'RUNNING';
}

export const JOB_POLL_INTERVAL_MS = 1500;

export function jobRefetchInterval(job: BackupJob | undefined): number | false {
  return isJobActive(job) ? JOB_POLL_INTERVAL_MS : false;
}

export function errorCodeKey(code: BackupErrorCode): string {
  switch (code) {
    case 'WRONG_PASSWORD':
      return 'backup:errorCode.WRONG_PASSWORD';
    case 'PASSWORD_REQUIRED':
      return 'backup:errorCode.PASSWORD_REQUIRED';
    case 'CORRUPTED':
      return 'backup:errorCode.CORRUPTED';
    case 'CHECKSUM_MISMATCH':
      return 'backup:errorCode.CHECKSUM_MISMATCH';
    case 'UNSUPPORTED_FORMAT':
      return 'backup:errorCode.UNSUPPORTED_FORMAT';
    case 'SCHEMA_TOO_NEW':
      return 'backup:errorCode.SCHEMA_TOO_NEW';
    case 'UNSAFE_ENTRY':
      return 'backup:errorCode.UNSAFE_ENTRY';
    case 'TOO_LARGE':
      return 'backup:errorCode.TOO_LARGE';
    case 'SERVICE_UNAVAILABLE':
      return 'backup:errorCode.SERVICE_UNAVAILABLE';
    case 'STORAGE_UNAVAILABLE':
      return 'backup:errorCode.STORAGE_UNAVAILABLE';
    case 'INVALID_DUMP':
      return 'backup:errorCode.INVALID_DUMP';
    case 'BUSY':
      return 'backup:errorCode.BUSY';
    case 'INTERNAL':
      return 'backup:errorCode.INTERNAL';
    default: {
      const exhaustive: never = code;
      return exhaustive;
    }
  }
}

/** Friendly text for a failed job: mapped by `errorCode`, falling back to the server `error`. */
export function jobErrorMessage(job: Pick<BackupJob, 'error' | 'errorCode'>, t: TFunction): string | null {
  if (job.errorCode) return t(errorCodeKey(job.errorCode));
  return job.error ?? null;
}

export function jobStatusColor(status: BackupJobStatus): string {
  switch (status) {
    case 'QUEUED':
      return 'gray';
    case 'RUNNING':
      return 'blue';
    case 'SUCCEEDED':
      return 'teal';
    case 'FAILED':
      return 'red';
    default: {
      const exhaustive: never = status;
      return exhaustive;
    }
  }
}

export function stepStatusColor(status: BackupStepStatus): string {
  switch (status) {
    case 'PENDING':
      return 'gray';
    case 'RUNNING':
      return 'blue';
    case 'DONE':
      return 'teal';
    case 'WARNING':
      return 'yellow';
    case 'FAILED':
      return 'red';
    case 'SKIPPED':
      return 'gray';
    default: {
      const exhaustive: never = status;
      return exhaustive;
    }
  }
}

export function componentStatusColor(status: ComponentStatus): string {
  switch (status) {
    case 'INCLUDED':
    case 'VALID':
    case 'RESTORED':
      return 'teal';
    case 'SKIPPED':
      return 'yellow';
    case 'FAILED':
      return 'red';
    default: {
      const exhaustive: never = status;
      return exhaustive;
    }
  }
}

const MODULE_PREFIX = 'module:';
const SERVICE_COMPONENTS = ['auth', 'registry', 'core', 'files'] as const;

export function componentLabel(name: string, t: TFunction): string {
  if (name.startsWith(MODULE_PREFIX)) return t('backup:component.module', { key: name.slice(MODULE_PREFIX.length) });
  const known = SERVICE_COMPONENTS.find((c) => c === name);
  return known ? t(`backup:component.${known}`) : name;
}

/** Message for a failed request, with friendly texts for the statuses the backup API uses. */
export function backupRequestError(error: unknown, t: TFunction): string {
  switch (getStatus(error)) {
    case 413:
      return t('backup:errors.tooLarge');
    case 429:
      return t('backup:errors.rateLimited');
    default:
      return getErrorMessage(error, t('common:errors.generic'));
  }
}

/** One-shot, browser-native streaming download of a single-use ticket URL (never fetched as a blob). */
export function triggerDownload(url: string): void {
  const link = document.createElement('a');
  link.href = url;
  link.download = '';
  link.rel = 'noopener';
  link.style.display = 'none';
  document.body.appendChild(link);
  link.click();
  link.remove();
}

export const BACKUP_FILE_ACCEPT = '.zip,.enc';

export interface RestoreTarget {
  source: RestoreSource;
  /** uploadId (UPLOAD) or backup id (STORED) */
  id: string;
  fileName: string;
  sizeBytes: number;
  encrypted: boolean;
}

/** Strict match of the typed restore phrase: same case, no trimming, no extra or missing spaces. */
export function isRestorePhraseConfirmed(typed: string, phrase: string): boolean {
  return phrase.length > 0 && typed === phrase;
}

/** Identifies what was validated, so "Restore" only unlocks for the exact same file and password. */
export function validationKey(target: RestoreTarget, password: string): string {
  return JSON.stringify([target.source, target.id, password]);
}
