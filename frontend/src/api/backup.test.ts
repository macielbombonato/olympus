import { beforeEach, describe, expect, it, vi } from 'vitest';

const { api } = vi.hoisted(() => ({
  api: { get: vi.fn(), post: vi.fn(), put: vi.fn(), patch: vi.fn(), delete: vi.fn() },
}));

vi.mock('./client', () => ({ api }));

const { backupApi, RESTORE_CONFIRMATION } = await import('./backup');

describe('backupApi', () => {
  beforeEach(() => {
    for (const fn of Object.values(api)) fn.mockReset().mockResolvedValue({ data: { id: '1' } });
  });

  it('maps the read and write endpoints', async () => {
    await backupApi.overview();
    expect(api.get).toHaveBeenCalledWith('/core/backups/overview');
    await backupApi.list();
    expect(api.get).toHaveBeenCalledWith('/core/backups');
    await backupApi.create({ password: 'secret-pass', includeFiles: true, includeModules: false });
    expect(api.post).toHaveBeenCalledWith('/core/backups', {
      password: 'secret-pass',
      includeFiles: true,
      includeModules: false,
    });
    await backupApi.downloadTicket('b1');
    expect(api.post).toHaveBeenCalledWith('/core/backups/b1/download-ticket');
    await backupApi.remove('b1');
    expect(api.delete).toHaveBeenCalledWith('/core/backups/b1');
    await backupApi.removeUpload('u1');
    expect(api.delete).toHaveBeenCalledWith('/core/backups/uploads/u1');
    await backupApi.restore({ source: 'STORED', id: 'b1', dryRun: false, confirmation: RESTORE_CONFIRMATION });
    expect(api.post).toHaveBeenCalledWith('/core/backups/restore', {
      source: 'STORED',
      id: 'b1',
      dryRun: false,
      confirmation: 'RESTORE',
    });
    await backupApi.jobs();
    expect(api.get).toHaveBeenCalledWith('/core/backups/jobs');
    await backupApi.job('j1');
    expect(api.get).toHaveBeenCalledWith('/core/backups/jobs/j1');
  });

  it('uploads the raw file with its encoded name, no timeout and progress reporting', async () => {
    const file = new File(['payload'], 'backup é.zip');
    const progress = vi.fn();
    await backupApi.upload(file, progress);
    const [url, body, config] = api.post.mock.calls[0];
    expect(url).toBe('/core/backups/uploads');
    expect(body).toBe(file);
    expect(config.headers).toEqual({
      'Content-Type': 'application/octet-stream',
      'X-Backup-File-Name': encodeURIComponent('backup é.zip'),
    });
    expect(config.timeout).toBe(0);
    config.onUploadProgress({ progress: 0.426, loaded: 1, total: 2 });
    config.onUploadProgress({ loaded: 1, total: 4 });
    config.onUploadProgress({ loaded: 1 });
    config.onUploadProgress({ progress: 7, loaded: 1, total: 1 });
    expect(progress.mock.calls.map((c) => c[0])).toEqual([43, 25, 0, 100]);
  });

  it('uploads without a progress callback', async () => {
    await backupApi.upload(new File(['x'], 'a.zip'));
    const [, , config] = api.post.mock.calls[0];
    expect(() => config.onUploadProgress({ loaded: 1, total: 2 })).not.toThrow();
  });
});
