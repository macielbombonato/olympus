import { AxiosError, type AxiosResponse } from 'axios';
import type { TFunction } from 'i18next';
import { describe, expect, it } from 'vitest';
import {
  BACKUP_ERROR_CODES,
  BACKUP_JOB_STATUSES,
  BACKUP_STEP_KEYS,
  type BackupStepStatus,
  type ComponentStatus,
} from '../../api/backup';
import i18n from '../../i18n';
import {
  backupRequestError,
  componentLabel,
  componentStatusColor,
  errorCodeKey,
  formatBytes,
  isJobActive,
  isRestorePhraseConfirmed,
  jobErrorMessage,
  jobRefetchInterval,
  jobStatusColor,
  stepStatusColor,
  validationKey,
} from './backupUtils';

const t = i18n.getFixedT('en') as TFunction;
const tPt = i18n.getFixedT('pt-BR') as TFunction;

function httpError(status: number, data: unknown = {}) {
  return new AxiosError('failed', undefined, undefined, undefined, { status, data } as AxiosResponse);
}

describe('formatBytes', () => {
  it('formats sizes with the right unit and precision', () => {
    expect(formatBytes(0)).toBe('0 B');
    expect(formatBytes(-5)).toBe('0 B');
    expect(formatBytes(null)).toBe('0 B');
    expect(formatBytes(undefined)).toBe('0 B');
    expect(formatBytes(Number.NaN)).toBe('0 B');
    expect(formatBytes(512)).toBe('512 B');
    expect(formatBytes(1024)).toBe('1 KB');
    expect(formatBytes(1536)).toBe('1.5 KB');
    expect(formatBytes(15 * 1024)).toBe('15 KB');
    expect(formatBytes(5 * 1024 * 1024)).toBe('5 MB');
    expect(formatBytes(2 * 1024 ** 3)).toBe('2 GB');
    expect(formatBytes(3 * 1024 ** 4)).toBe('3 TB');
    expect(formatBytes(2048 * 1024 ** 4)).toBe('2048 TB');
  });
});

describe('job helpers', () => {
  it('knows which jobs are still running and when to poll', () => {
    expect(isJobActive({ status: 'QUEUED' })).toBe(true);
    expect(isJobActive({ status: 'RUNNING' })).toBe(true);
    expect(isJobActive({ status: 'SUCCEEDED' })).toBe(false);
    expect(isJobActive({ status: 'FAILED' })).toBe(false);
    expect(isJobActive(undefined)).toBe(false);
    expect(jobRefetchInterval(undefined)).toBe(false);
    expect(jobRefetchInterval({ status: 'RUNNING' } as never)).toBe(1500);
    expect(jobRefetchInterval({ status: 'FAILED' } as never)).toBe(false);
  });

  it('maps every job status, step status and component status to a color', () => {
    expect(BACKUP_JOB_STATUSES.map(jobStatusColor)).toEqual(['gray', 'blue', 'teal', 'red']);
    const steps: BackupStepStatus[] = ['PENDING', 'RUNNING', 'DONE', 'WARNING', 'FAILED', 'SKIPPED'];
    expect(steps.map(stepStatusColor)).toEqual(['gray', 'blue', 'teal', 'yellow', 'red', 'gray']);
    const components: ComponentStatus[] = ['INCLUDED', 'VALID', 'RESTORED', 'SKIPPED', 'FAILED'];
    expect(components.map(componentStatusColor)).toEqual(['teal', 'teal', 'teal', 'yellow', 'red']);
  });

  it('keeps a validation key unique per source, id and password', () => {
    const target = { source: 'UPLOAD', id: 'u1', fileName: 'a.zip', sizeBytes: 1, encrypted: true } as const;
    expect(validationKey(target, 'pw')).toBe(validationKey({ ...target }, 'pw'));
    expect(validationKey(target, 'pw')).not.toBe(validationKey(target, 'other'));
    expect(validationKey(target, 'pw')).not.toBe(validationKey({ ...target, source: 'STORED' }, 'pw'));
  });
});

describe('error code messages', () => {
  it('has an English and a pt-BR text for every error code', () => {
    for (const code of BACKUP_ERROR_CODES) {
      const key = errorCodeKey(code);
      expect(key).toBe(`backup:errorCode.${code}`);
      expect(t(key)).not.toBe(key);
      expect(tPt(key)).not.toBe(key);
      expect(tPt(key)).not.toBe(t(key));
    }
  });

  it('prefers the mapped code, then the server error, then nothing', () => {
    expect(jobErrorMessage({ errorCode: 'WRONG_PASSWORD', error: 'raw' }, t)).toBe(
      'Wrong password. Check it and try again.',
    );
    expect(jobErrorMessage({ errorCode: null, error: 'raw failure' }, t)).toBe('raw failure');
    expect(jobErrorMessage({}, t)).toBeNull();
  });

  it('has a label for every step key in both languages', () => {
    for (const key of BACKUP_STEP_KEYS) {
      expect(i18n.exists(`backup:steps.${key}`, { lng: 'en' })).toBe(true);
      expect(i18n.exists(`backup:steps.${key}`, { lng: 'pt-BR' })).toBe(true);
    }
  });
});

describe('componentLabel', () => {
  it('uses friendly names for platform components and the key for modules', () => {
    expect(componentLabel('auth', t)).toBe('Authentication (users, groups, tenants)');
    expect(componentLabel('registry', t)).toBe('Module registry');
    expect(componentLabel('core', t)).toBe('Core (audit, fields, file metadata)');
    expect(componentLabel('files', t)).toBe('Uploaded files');
    expect(componentLabel('module:tasks', t)).toBe('Module tasks');
    expect(componentLabel('mystery', t)).toBe('mystery');
    expect(componentLabel('auth', tPt)).toBe('Autenticação (usuários, grupos, tenants)');
    expect(componentLabel('module:tasks', tPt)).toBe('Módulo tasks');
  });
});

describe('backupRequestError', () => {
  it('translates payload-too-large and rate-limit and falls back to the problem detail', () => {
    expect(backupRequestError(httpError(413), t)).toBe('The file is larger than the maximum upload size.');
    expect(backupRequestError(httpError(429), t)).toBe('Too many requests. Wait a moment and try again.');
    expect(backupRequestError(httpError(409, { detail: 'A backup is already running' }), t)).toBe(
      'A backup is already running',
    );
    expect(backupRequestError(new Error('boom'), t)).toBe('boom');
  });
});

describe('isRestorePhraseConfirmed', () => {
  it('only accepts the exact phrase: same case, no extra, missing or surrounding spaces', () => {
    const phrase = t('backup:restore.confirmPhrase');
    expect(phrase).toBe('RESTORE BACKUP');
    expect(tPt('backup:restore.confirmPhrase')).toBe('RESTAURAR BACKUP');
    expect(isRestorePhraseConfirmed('RESTORE BACKUP', phrase)).toBe(true);
    for (const typed of ['', 'RESTORE', 'restore backup', 'Restore Backup', 'RESTORE  BACKUP', ' RESTORE BACKUP', 'RESTORE BACKUP ', 'RESTOREBACKUP']) {
      expect(isRestorePhraseConfirmed(typed, phrase)).toBe(false);
    }
    expect(isRestorePhraseConfirmed('', '')).toBe(false);
  });
});
