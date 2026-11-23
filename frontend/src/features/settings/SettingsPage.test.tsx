// @vitest-environment jsdom
import { AxiosError, type AxiosResponse } from 'axios';
import userEvent from '@testing-library/user-event';
import { AppShell } from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import { Route, Routes } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { BackupFile, BackupJob, BackupOverview, BackupReport } from '../../api/backup';
import { RequirePermission } from '../../auth/guards';
import { P, SETTINGS_PERMISSIONS } from '../../auth/permissions';
import { Sidebar } from '../../layout/Sidebar';
import { makeMe } from '../../test/mb-cov/fixtures';
import { authValue, renderUi } from '../../test/mb-cov/render';
import { SettingsPage } from './SettingsPage';

const mocks = vi.hoisted(() => ({
  overview: vi.fn(),
  list: vi.fn(),
  create: vi.fn(),
  downloadTicket: vi.fn(),
  remove: vi.fn(),
  upload: vi.fn(),
  removeUpload: vi.fn(),
  restore: vi.fn(),
  jobs: vi.fn(),
  job: vi.fn(),
  uiModules: vi.fn(),
}));

vi.mock('../../api/backup', async (importOriginal) => ({
  ...(await importOriginal<Record<string, unknown>>()),
  backupApi: mocks,
}));
vi.mock('../../api/registry', () => ({ registryApi: { uiModules: mocks.uiModules } }));

const overview: BackupOverview = {
  maxUploadBytes: 1000,
  retentionCount: 5,
  retentionDays: 30,
  minPasswordLength: 8,
  busy: false,
  modules: [
    { key: 'tasks', name: 'Tasks', enabled: true, healthStatus: 'UP', backupSupported: true },
    {
      key: 'billing',
      name: 'Billing',
      enabled: false,
      healthStatus: 'DOWN',
      backupSupported: false,
      reason: 'No backup endpoint',
    },
    { key: 'odd', name: 'Odd', enabled: true, healthStatus: 'WEIRD', backupSupported: true },
  ],
};

const storedFile: BackupFile = {
  id: 'bk-1',
  fileName: 'olympus-2026-11-20.zip.enc',
  sizeBytes: 5 * 1024 * 1024,
  createdAt: '2026-11-20T10:00:00.000Z',
  createdBy: 'rootuser',
  encrypted: true,
  platformVersion: '1.0.0',
  formatVersion: 1,
  includesFiles: true,
  modulesIncluded: ['tasks'],
  modulesSkipped: [{ key: 'billing', name: 'Billing', reason: 'unsupported' }],
  warnings: ['Module tasks was slow'],
};

const plainFile: BackupFile = {
  ...storedFile,
  id: 'bk-2',
  fileName: 'plain.zip',
  encrypted: false,
  createdBy: null,
  includesFiles: false,
  modulesIncluded: [],
  modulesSkipped: [{ key: 'x', reason: 'r' }],
  warnings: [],
};

const report: BackupReport = {
  formatVersion: 1,
  backupCreatedAt: '2026-11-20T10:00:00.000Z',
  platformVersion: '1.0.0',
  encrypted: true,
  sessionInvalidated: true,
  warnings: ['Avatar files are missing'],
  modulesWithoutBackup: [{ key: 'billing', name: 'Billing', reason: 'no endpoint' }, { key: 'raw', reason: 'n/a' }],
  components: [
    {
      name: 'auth',
      kind: 'SERVICE',
      status: 'VALID',
      schemaVersion: '12',
      targetSchemaVersion: '14',
      rows: 42,
      tables: [
        { name: 'users', rows: 30, skippedColumns: ['legacy_col'] },
        { name: 'groups', rows: 12 },
      ],
    },
    { name: 'registry', kind: 'SERVICE', status: 'INCLUDED', schemaVersion: '3' },
    { name: 'core', kind: 'SERVICE', status: 'RESTORED', targetSchemaVersion: '5', detail: 'all good' },
    { name: 'files', kind: 'FILES', status: 'SKIPPED', files: 3, bytes: 2048 },
    { name: 'module:tasks', kind: 'MODULE', status: 'FAILED', rows: 0 },
  ],
};

const PHRASE = 'RESTORE BACKUP';
const WARNING_TEXT = /puts the server under high load/;

function makeJob(partial: Partial<BackupJob> = {}): BackupJob {
  return {
    id: 'job-1',
    type: 'EXPORT',
    status: 'RUNNING',
    createdAt: '2026-11-21T10:00:00.000Z',
    requestedBy: 'rootuser',
    progress: 45,
    currentStep: 'CORE',
    steps: [
      { key: 'PREPARE', status: 'DONE' },
      { key: 'AUTH', status: 'WARNING', detail: 'slow table' },
      { key: 'REGISTRY', status: 'FAILED' },
      { key: 'CORE', status: 'RUNNING' },
      { key: 'FILES', status: 'SKIPPED' },
      { key: 'MODULES', status: 'PENDING' },
    ],
    ...partial,
  };
}

function httpError(status: number, data: unknown = {}) {
  return new AxiosError('failed', undefined, undefined, undefined, { status, data } as AxiosResponse);
}

function bigFile(name: string, size: number) {
  return new File([new Uint8Array(size)], name);
}

function renderPage(me = makeMe({ root: true })) {
  return renderUi(
    <Routes>
      <Route path="/settings" element={<SettingsPage />} />
      <Route path="/login" element={<div>login screen</div>} />
    </Routes>,
    { me, route: '/settings' },
  );
}

function renderSidebar(me = makeMe({ root: true })) {
  return renderUi(
    <AppShell>
      <Sidebar collapsed={false} onToggleCollapsed={vi.fn()} onNavigate={vi.fn()} />
    </AppShell>,
    { me },
  );
}

function spyDownloads() {
  const clicked: string[] = [];
  const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) {
    clicked.push(this.getAttribute('href') ?? '');
  });
  return { clicked, restore: () => click.mockRestore() };
}

/** Opens "Download backup", reads the load warning and moves on to the options. */
async function openBackupOptions(user: ReturnType<typeof userEvent.setup>) {
  await user.click(await screen.findByRole('button', { name: 'Download backup' }));
  const warning = await screen.findByRole('dialog', { name: 'Before downloading the backup' });
  await user.click(within(warning).getByRole('button', { name: 'I understand, continue' }));
  return screen.findByRole('dialog', { name: 'Backup options' });
}

async function uploadEncryptedFile(user: ReturnType<typeof userEvent.setup>, name = 'prod.zip.enc') {
  mocks.upload.mockResolvedValue({
    uploadId: 'up-1',
    fileName: name,
    sizeBytes: 500,
    encrypted: true,
    uploadedAt: '2026-11-21T10:00:00.000Z',
  });
  await user.upload(await screen.findByTestId('backup-file-input'), bigFile(name, 500));
  await screen.findByText(name);
}

beforeEach(() => {
  notifications.clean();
  for (const fn of Object.values(mocks)) fn.mockReset();
  mocks.overview.mockResolvedValue(overview);
  mocks.list.mockResolvedValue([storedFile, plainFile]);
  mocks.jobs.mockResolvedValue([]);
  mocks.job.mockResolvedValue(makeJob({ status: 'SUCCEEDED', progress: 100, currentStep: null }));
  mocks.uiModules.mockResolvedValue([]);
  mocks.remove.mockResolvedValue(undefined);
  mocks.removeUpload.mockResolvedValue(undefined);
});

describe('Settings menu item and route', () => {
  it('shows Administration → Settings for root and for either backup permission', async () => {
    const root = renderSidebar();
    expect(await screen.findByRole('link', { name: 'Settings' })).toHaveAttribute('href', '/settings');
    root.unmount();

    const exportOnly = renderSidebar(makeMe({ permissions: [P.BACKUP_EXPORT] }));
    expect(await screen.findByRole('link', { name: 'Settings' })).toHaveAttribute('href', '/settings');
    expect(screen.queryByRole('link', { name: 'Backup and restore' })).not.toBeInTheDocument();
    exportOnly.unmount();

    const importOnly = renderSidebar(makeMe({ permissions: [P.BACKUP_IMPORT] }));
    expect(await screen.findByRole('link', { name: 'Settings' })).toHaveAttribute('href', '/settings');
    importOnly.unmount();
  });

  it('hides the menu item and blocks the route without a backup permission', async () => {
    const none = renderSidebar(makeMe({ permissions: [P.USER_LIST] }));
    await screen.findByRole('link', { name: 'Users' });
    expect(screen.queryByRole('link', { name: 'Settings' })).not.toBeInTheDocument();
    none.unmount();

    const allowed = renderUi(
      <RequirePermission anyOf={SETTINGS_PERMISSIONS}>
        <div>settings allowed</div>
      </RequirePermission>,
      { me: makeMe({ permissions: [P.BACKUP_IMPORT] }) },
    );
    expect(screen.getByText('settings allowed')).toBeInTheDocument();
    allowed.unmount();
    renderUi(
      <RequirePermission anyOf={SETTINGS_PERMISSIONS}>
        <div>settings allowed</div>
      </RequirePermission>,
      { me: makeMe({ permissions: [P.USER_LIST] }) },
    );
    expect(screen.getByText('Access denied')).toBeInTheDocument();
  });
});

describe('Settings page sections and permissions', () => {
  it('shows the page, both actions, what is included and every backup section for root', async () => {
    renderPage();
    expect(await screen.findByRole('heading', { name: 'Settings' })).toBeInTheDocument();
    expect(screen.getByText('Administration')).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Backup and restore' })).toBeInTheDocument();
    expect(await screen.findByRole('heading', { name: 'Download backup' })).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Restore backup' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Download backup' })).toBeEnabled();
    expect(screen.getByRole('button', { name: 'Restore backup' })).toBeEnabled();
    expect(screen.getByText('This action cannot be undone')).toBeInTheDocument();

    const contents = screen.getByRole('list', { name: 'What the backup includes' });
    for (const item of [
      'All users (including password hashes and profiles)',
      'Groups and group memberships',
      'Permissions granted to groups and directly to users',
      'Tenants and their branding (name, colors and icon)',
      'Custom fields and their values',
      'Registered modules: routes, menus, permissions and translations',
    ]) {
      expect(within(contents).getByText(item)).toBeInTheDocument();
    }

    expect(screen.getByRole('heading', { name: 'Backups on the server' })).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Restore from a file' })).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Recent operations' })).toBeInTheDocument();
    expect(screen.getByText('New to backups? Start here')).toBeInTheDocument();
    expect(screen.getByText('Open Administration → Settings, section Backup and restore.')).toBeInTheDocument();
    expect(screen.getByText('Click Restore and type RESTORE BACKUP to confirm.')).toBeInTheDocument();
    expect(screen.getByText('Sessions and refresh tokens. Everyone, including you, has to sign in again after a restore.')).toBeInTheDocument();

    expect(screen.getByText('2 of 3 modules have their data included in the backup.')).toBeInTheDocument();
    expect(screen.getByText('Data NOT included in the backup')).toBeInTheDocument();
    expect(screen.getByText('Reason: No backup endpoint')).toBeInTheDocument();
    expect(screen.getAllByText('Included in the backup')).toHaveLength(2);
    expect(screen.getByText('Disabled')).toBeInTheDocument();
    expect(screen.getByText('No operations yet.')).toBeInTheDocument();
  });

  it('with only BACKUP_EXPORT offers the download and explains why restore is unavailable', async () => {
    renderPage(makeMe({ permissions: [P.BACKUP_EXPORT] }));
    expect(await screen.findByRole('button', { name: 'Download backup' })).toBeEnabled();
    expect(screen.getByText(/You need the "Restore backup" permission \(BACKUP_IMPORT\)/)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Restore backup' })).not.toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'Restore from a file' })).not.toBeInTheDocument();
    await screen.findByText('plain.zip');
    expect(screen.queryByRole('button', { name: /Restore plain.zip/ })).not.toBeInTheDocument();
  });

  it('with only BACKUP_IMPORT offers the restore and explains why the download is unavailable', async () => {
    renderPage(makeMe({ permissions: [P.BACKUP_IMPORT] }));
    expect(await screen.findByRole('button', { name: 'Restore backup' })).toBeEnabled();
    expect(screen.getByText(/You need the "Export backup" permission \(BACKUP_EXPORT\)/)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Download backup' })).not.toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Restore from a file' })).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'Backups on the server' })).not.toBeInTheDocument();
    expect(mocks.list).not.toHaveBeenCalled();
  });

  it('the restore action jumps to the upload area', async () => {
    const user = userEvent.setup();
    renderPage();
    await user.click(await screen.findByRole('button', { name: 'Restore backup' }));
    expect(screen.getByRole('button', { name: 'Choose or drop a backup file' })).toHaveFocus();
  });

  it('disables both actions while another operation is busy', async () => {
    mocks.overview.mockResolvedValue({ ...overview, busy: true });
    renderPage();
    expect(await screen.findByRole('button', { name: 'Download backup' })).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Restore backup' })).toBeDisabled();
    expect(screen.getByText('Another backup operation is running. Wait for it to finish.')).toBeInTheDocument();
  });

  it('shows module and overview errors', async () => {
    mocks.overview.mockResolvedValue({ ...overview, modules: [], modulesError: 'registry is down' });
    renderPage();
    expect(await screen.findByText(/module list could not be loaded: registry is down/)).toBeInTheDocument();
    expect(screen.queryByText(/modules have their data included/)).not.toBeInTheDocument();
  });

  it('warns that backup and restore are disabled when the server directory is unusable', async () => {
    mocks.overview.mockResolvedValue({ ...overview, storageError: 'AccessDeniedException: /data/backups/backups' });
    renderPage();
    expect(await screen.findByText('Backup and restore are disabled')).toBeInTheDocument();
    expect(screen.getByText(/not writable \(AccessDeniedException: \/data\/backups\/backups\)/)).toBeInTheDocument();
  });

  it('shows an empty modules hint and offers a retry when the overview fails', async () => {
    mocks.overview.mockRejectedValueOnce(httpError(500, { detail: 'overview exploded' }));
    const user = userEvent.setup();
    renderPage();
    expect(await screen.findByText('overview exploded')).toBeInTheDocument();
    mocks.overview.mockResolvedValue({ ...overview, modules: [] });
    await user.click(screen.getByRole('button', { name: 'Try again' }));
    expect(await screen.findByText('No modules are registered.')).toBeInTheDocument();
  });
});

describe('download backup', () => {
  it('warns that the server may become unstable and starts nothing when the user cancels', async () => {
    const user = userEvent.setup();
    renderPage();
    await user.click(await screen.findByRole('button', { name: 'Download backup' }));
    const warning = await screen.findByRole('dialog', { name: 'Before downloading the backup' });
    expect(within(warning).getByText('The server may become unstable')).toBeInTheDocument();
    expect(within(warning).getByText(WARNING_TEXT)).toBeInTheDocument();
    expect(within(warning).getByText('Prefer doing it outside peak hours.')).toBeInTheDocument();
    expect(within(warning).getByRole('list', { name: 'What the backup includes' })).toBeInTheDocument();
    expect(within(warning).queryByLabelText(/^Encryption password/)).not.toBeInTheDocument();

    await user.click(within(warning).getByRole('button', { name: 'Cancel' }));
    await waitFor(() =>
      expect(screen.queryByRole('dialog', { name: 'Before downloading the backup' })).not.toBeInTheDocument(),
    );
    expect(mocks.create).not.toHaveBeenCalled();
    expect(mocks.downloadTicket).not.toHaveBeenCalled();
  });

  it('after the warning requires a long enough matching password, then generates and downloads automatically', async () => {
    mocks.create.mockResolvedValue(makeJob());
    mocks.job
      .mockResolvedValueOnce(makeJob())
      .mockResolvedValue(makeJob({ status: 'SUCCEEDED', progress: 100, currentStep: null, backupId: 'bk-9', steps: [] }));
    mocks.downloadTicket.mockResolvedValue({ url: '/api/core/backups/download/auto', expiresAt: 'x' });
    const downloads = spyDownloads();
    const user = userEvent.setup();
    renderPage();
    const dialog = await openBackupOptions(user);
    const submit = within(dialog).getByRole('button', { name: 'Generate and download' });
    const password = within(dialog).getByLabelText(/^Encryption password/);
    const confirm = within(dialog).getByLabelText(/^Confirm the encryption password/);

    await user.type(password, 'short');
    expect(within(dialog).getByText('Use at least 8 characters')).toBeInTheDocument();
    expect(submit).toBeDisabled();

    await user.clear(password);
    await user.type(password, 'long-enough-1');
    expect(submit).toBeDisabled();
    await user.type(confirm, 'different');
    expect(within(dialog).getByText('Passwords do not match')).toBeInTheDocument();
    expect(submit).toBeDisabled();

    await user.clear(confirm);
    await user.type(confirm, 'long-enough-1');
    expect(submit).toBeEnabled();
    expect(within(dialog).queryByLabelText('I understand the file will not be encrypted')).not.toBeInTheDocument();
    expect(mocks.create).not.toHaveBeenCalled();
    await user.click(submit);

    await waitFor(() =>
      expect(mocks.create).toHaveBeenCalledWith({ password: 'long-enough-1', includeFiles: true, includeModules: true }),
    );
    expect(await screen.findByText('Backup started. The download starts automatically when it is ready.')).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByRole('dialog', { name: 'Backup options' })).not.toBeInTheDocument());
    await waitFor(() => expect(mocks.downloadTicket).toHaveBeenCalledWith('bk-9'), { timeout: 5000 });
    await waitFor(() => expect(downloads.clicked).toEqual(['/api/core/backups/download/auto']));
    expect(mocks.downloadTicket).toHaveBeenCalledTimes(1);
    downloads.restore();
  });

  it('does not download when the generated backup fails', async () => {
    mocks.create.mockResolvedValue(makeJob({ status: 'QUEUED', currentStep: null, steps: [] }));
    mocks.job.mockResolvedValue(makeJob({ status: 'FAILED', progress: 20, currentStep: null, errorCode: 'INTERNAL', steps: [] }));
    const user = userEvent.setup();
    renderPage();
    const dialog = await openBackupOptions(user);
    await user.click(within(dialog).getByLabelText('I understand the file will not be encrypted'));
    await user.click(within(dialog).getByRole('button', { name: 'Generate and download' }));
    expect(await screen.findByText('An internal error occurred. Check the server logs.', {}, { timeout: 5000 })).toBeInTheDocument();
    expect(mocks.downloadTicket).not.toHaveBeenCalled();
  });

  it('requires an explicit acknowledgement for an unencrypted backup and honors the switches', async () => {
    mocks.create.mockResolvedValue(makeJob({ status: 'QUEUED', currentStep: null, steps: [] }));
    const user = userEvent.setup();
    renderPage();
    const dialog = await openBackupOptions(user);
    const submit = within(dialog).getByRole('button', { name: 'Generate and download' });
    expect(submit).toBeDisabled();

    await user.click(within(dialog).getByRole('switch', { name: /Include uploaded files/ }));
    await user.click(within(dialog).getByRole('switch', { name: /Include module data/ }));
    await user.click(within(dialog).getByLabelText('I understand the file will not be encrypted'));
    expect(submit).toBeEnabled();

    await user.type(within(dialog).getByLabelText(/^Confirm the encryption password/), 'x');
    expect(submit).toBeDisabled();
    await user.clear(within(dialog).getByLabelText(/^Confirm the encryption password/));

    await user.click(submit);
    await waitFor(() =>
      expect(mocks.create).toHaveBeenCalledWith({ password: undefined, includeFiles: false, includeModules: false }),
    );
  });

  it('closes the options without starting anything on cancel', async () => {
    const user = userEvent.setup();
    renderPage();
    const dialog = await openBackupOptions(user);
    await user.click(within(dialog).getByRole('button', { name: 'Cancel' }));
    await waitFor(() => expect(screen.queryByRole('dialog', { name: 'Backup options' })).not.toBeInTheDocument());
    expect(mocks.create).not.toHaveBeenCalled();
  });

  it('reports a busy conflict and rate limiting from the server', async () => {
    const user = userEvent.setup();
    renderPage();
    const dialog = await openBackupOptions(user);
    await user.click(within(dialog).getByLabelText('I understand the file will not be encrypted'));
    mocks.create.mockRejectedValueOnce(httpError(409, { detail: 'A backup job is already running' }));
    await user.click(within(dialog).getByRole('button', { name: 'Generate and download' }));
    expect(await screen.findByText('A backup job is already running')).toBeInTheDocument();

    mocks.create.mockRejectedValueOnce(httpError(429));
    await user.click(within(dialog).getByRole('button', { name: 'Generate and download' }));
    expect(await screen.findByText('Too many requests. Wait a moment and try again.')).toBeInTheDocument();
  });
});

describe('stored backups', () => {
  it('lists backups with retention info and badges', async () => {
    renderPage();
    expect(await screen.findByText('olympus-2026-11-20.zip.enc')).toBeInTheDocument();
    expect(screen.getByText('The server keeps the last 5 backups for up to 30 days.')).toBeInTheDocument();
    expect(screen.getByText(/disappear if the cluster is destroyed/)).toBeInTheDocument();
    expect(screen.getAllByText('5 MB')).toHaveLength(2);
    expect(screen.getByText('Encrypted')).toBeInTheDocument();
    expect(screen.getAllByText('Not encrypted').length).toBeGreaterThan(0);
    expect(screen.getByText('by rootuser')).toBeInTheDocument();
    expect(screen.getByText('Modules included: tasks')).toBeInTheDocument();
    expect(screen.getByText('Modules skipped: Billing')).toBeInTheDocument();
    expect(screen.getByText('Modules skipped: x')).toBeInTheDocument();
    expect(screen.getByText('Warning: Module tasks was slow')).toBeInTheDocument();
    expect(screen.getByText('Uploaded files not included')).toBeInTheDocument();
  });

  it('shows an empty state and a load error', async () => {
    mocks.list.mockResolvedValueOnce([]);
    const view = renderPage();
    expect(await screen.findByText('No backups yet')).toBeInTheDocument();
    view.unmount();

    mocks.list.mockRejectedValue(httpError(500));
    renderPage();
    expect(await screen.findByText('Could not load the backups.')).toBeInTheDocument();
  });

  it('warns about the server load, then downloads through a single-use ticket (not a blob)', async () => {
    mocks.downloadTicket.mockResolvedValue({ url: '/api/core/backups/download/abc', expiresAt: '2026-11-21T10:02:00.000Z' });
    const downloads = spyDownloads();
    const user = userEvent.setup();
    renderPage();
    await user.click(await screen.findByRole('button', { name: 'Download olympus-2026-11-20.zip.enc' }));
    const warning = await screen.findByRole('dialog', { name: 'Before downloading the backup' });
    expect(within(warning).getByText(WARNING_TEXT)).toBeInTheDocument();
    expect(mocks.downloadTicket).not.toHaveBeenCalled();
    await user.click(within(warning).getByRole('button', { name: 'I understand, download' }));
    await waitFor(() => expect(downloads.clicked).toEqual(['/api/core/backups/download/abc']));
    expect(mocks.downloadTicket).toHaveBeenCalledWith('bk-1');
    expect(document.querySelector('a[download]')).toBeNull();
    downloads.restore();
  });

  it('does not download a stored backup when the warning is cancelled', async () => {
    const user = userEvent.setup();
    renderPage();
    await user.click(await screen.findByRole('button', { name: 'Download plain.zip' }));
    const warning = await screen.findByRole('dialog', { name: 'Before downloading the backup' });
    await user.click(within(warning).getByRole('button', { name: 'Cancel' }));
    await waitFor(() =>
      expect(screen.queryByRole('dialog', { name: 'Before downloading the backup' })).not.toBeInTheDocument(),
    );
    expect(mocks.downloadTicket).not.toHaveBeenCalled();
  });

  it('reports a download failure', async () => {
    mocks.downloadTicket.mockRejectedValue(httpError(500, { detail: 'ticket store unavailable' }));
    const user = userEvent.setup();
    renderPage();
    await user.click(await screen.findByRole('button', { name: 'Download plain.zip' }));
    const warning = await screen.findByRole('dialog', { name: 'Before downloading the backup' });
    await user.click(within(warning).getByRole('button', { name: 'I understand, download' }));
    expect(await screen.findByText('ticket store unavailable')).toBeInTheDocument();
  });

  it('deletes only after confirmation and refreshes the list', async () => {
    const user = userEvent.setup();
    renderPage();
    await user.click(await screen.findByRole('button', { name: 'Delete plain.zip' }));
    expect(await screen.findByText(/Delete plain.zip from the server\?/)).toBeInTheDocument();
    expect(mocks.remove).not.toHaveBeenCalled();
    const dialog = await screen.findByRole('dialog');
    await user.click(within(dialog).getByRole('button', { name: 'Delete' }));
    await waitFor(() => expect(mocks.remove).toHaveBeenCalledWith('bk-2'));
    expect(await screen.findByText('Backup deleted')).toBeInTheDocument();
    await waitFor(() => expect(mocks.list.mock.calls.length).toBeGreaterThan(1));
  });

  it('keeps the backup when deletion fails', async () => {
    mocks.remove.mockRejectedValue(httpError(500, { detail: 'disk error' }));
    const user = userEvent.setup();
    renderPage();
    await user.click(await screen.findByRole('button', { name: 'Delete plain.zip' }));
    const dialog = await screen.findByRole('dialog');
    await user.click(within(dialog).getByRole('button', { name: 'Delete' }));
    expect(await screen.findByText('disk error')).toBeInTheDocument();
  });

  it('sends a stored backup to the restore flow', async () => {
    const user = userEvent.setup();
    renderPage();
    await user.click(await screen.findByRole('button', { name: 'Restore olympus-2026-11-20.zip.enc' }));
    expect(await screen.findByLabelText(/^Backup password/)).toBeInTheDocument();
    expect(screen.getByText(/Stored on the server/)).toBeInTheDocument();
    expect(screen.queryByTestId('backup-file-input')).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Remove file' }));
    expect(await screen.findByTestId('backup-file-input')).toBeInTheDocument();
    expect(mocks.removeUpload).not.toHaveBeenCalled();
  });
});

describe('upload', () => {
  it('rejects files above the limit on the client and files with the wrong extension', async () => {
    renderPage();
    const input = await screen.findByTestId('backup-file-input');
    fireEvent.change(input, { target: { files: [bigFile('huge.zip', 2000)] } });
    expect(await screen.findByText(/above the limit of 1000 B/)).toBeInTheDocument();
    expect(screen.getByText('Maximum file size: 1000 B')).toBeInTheDocument();

    fireEvent.change(input, { target: { files: [new File(['x'], 'notes.txt')] } });
    expect(await screen.findByText('Unsupported file. Choose a .zip or .enc backup.')).toBeInTheDocument();
    expect(mocks.upload).not.toHaveBeenCalled();
  });

  it('opens the file picker with the keyboard and accepts dropped files', async () => {
    mocks.upload.mockResolvedValue({
      uploadId: 'up-9',
      fileName: 'dropped.zip',
      sizeBytes: 300,
      encrypted: false,
      uploadedAt: '2026-11-21T10:00:00.000Z',
    });
    const pick = vi.spyOn(HTMLInputElement.prototype, 'click').mockImplementation(() => {});
    renderPage();
    const drop = await screen.findByRole('button', { name: 'Choose or drop a backup file' });
    expect(drop).toHaveAttribute('tabindex', '0');
    fireEvent.keyDown(drop, { key: 'Enter' });
    fireEvent.keyDown(drop, { key: ' ' });
    fireEvent.keyDown(drop, { key: 'a' });
    fireEvent.click(drop);
    expect(pick).toHaveBeenCalledTimes(3);
    pick.mockRestore();

    fireEvent.dragOver(drop);
    fireEvent.dragLeave(drop);
    fireEvent.dragOver(drop);
    fireEvent.drop(drop, { dataTransfer: { files: [] } });
    expect(mocks.upload).not.toHaveBeenCalled();
    fireEvent.dragOver(drop);
    fireEvent.drop(drop, { dataTransfer: { files: [bigFile('dropped.zip', 300)] } });
    expect(await screen.findByText('dropped.zip')).toBeInTheDocument();
    expect(screen.queryByLabelText(/^Backup password/)).not.toBeInTheDocument();
    expect(mocks.upload).toHaveBeenCalledWith(expect.any(File), expect.any(Function));
  });

  it('shows upload progress, then the uploaded file, and removes it on the server', async () => {
    let finish: (value: unknown) => void = () => {};
    mocks.upload.mockImplementation(
      (_file: File, onProgress: (p: number) => void) =>
        new Promise((resolve) => {
          onProgress(40);
          finish = resolve;
        }),
    );
    const user = userEvent.setup();
    renderPage();
    await user.upload(await screen.findByTestId('backup-file-input'), bigFile('prod.zip', 500));
    expect(await screen.findByText('Uploading... 40%')).toBeInTheDocument();
    expect(screen.getByRole('progressbar', { name: 'Upload progress' })).toBeInTheDocument();
    finish({ uploadId: 'up-1', fileName: 'prod.zip', sizeBytes: 500, encrypted: false, uploadedAt: 'x' });
    expect(await screen.findByText('prod.zip')).toBeInTheDocument();
    expect(screen.getByText(/500 B/)).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Remove file' }));
    await waitFor(() => expect(mocks.removeUpload).toHaveBeenCalledWith('up-1'));
    expect(await screen.findByTestId('backup-file-input')).toBeInTheDocument();
  });

  it('reports an upload rejected by the server and keeps the drop area', async () => {
    mocks.upload.mockRejectedValue(httpError(413));
    const user = userEvent.setup();
    renderPage();
    await user.upload(await screen.findByTestId('backup-file-input'), bigFile('prod.zip', 500));
    expect(await screen.findByText('The file is larger than the maximum upload size.')).toBeInTheDocument();
    expect(screen.getByTestId('backup-file-input')).toBeInTheDocument();
  });

  it('keeps the file selected when removing it on the server fails', async () => {
    mocks.removeUpload.mockRejectedValue(httpError(500, { detail: 'cannot remove' }));
    const user = userEvent.setup();
    renderPage();
    await uploadEncryptedFile(user);
    await user.click(screen.getByRole('button', { name: 'Remove file' }));
    expect(await screen.findByText('cannot remove')).toBeInTheDocument();
    expect(screen.getByText('prod.zip.enc')).toBeInTheDocument();
  });
});

describe('validate and restore', () => {
  async function validateUploaded(user: ReturnType<typeof userEvent.setup>) {
    mocks.restore.mockResolvedValueOnce(makeJob({ id: 'job-v', type: 'VALIDATE', status: 'QUEUED', currentStep: null, steps: [] }));
    mocks.job.mockResolvedValue(
      makeJob({ id: 'job-v', type: 'VALIDATE', status: 'SUCCEEDED', progress: 100, currentStep: null, report }),
    );
    await uploadEncryptedFile(user);
    expect(screen.getByRole('button', { name: 'Validate (simulation)' })).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Restore' })).toBeDisabled();
    await user.type(screen.getByLabelText(/^Backup password/), 'pw-1');
    await user.click(screen.getByRole('button', { name: 'Validate (simulation)' }));
    await screen.findByText('Validation succeeded. You can restore this file.');
  }

  async function openConfirm(user: ReturnType<typeof userEvent.setup>) {
    await user.click(screen.getByRole('button', { name: 'Restore' }));
    const dialog = await screen.findByRole('dialog', { name: 'Confirm restore' });
    return { dialog, field: within(dialog).getByLabelText(`Type ${PHRASE} to confirm`) };
  }

  function mockRestoreSucceeds(sessionInvalidated = true) {
    mocks.restore.mockResolvedValueOnce(makeJob({ id: 'job-r', type: 'RESTORE', status: 'RUNNING' }));
    mocks.job.mockResolvedValue(
      makeJob({
        id: 'job-r',
        type: 'RESTORE',
        status: 'SUCCEEDED',
        progress: 100,
        currentStep: null,
        report: { ...report, sessionInvalidated },
      }),
    );
  }

  it('validates with a dry run, shows the report and only then unlocks the destructive restore', async () => {
    const user = userEvent.setup();
    renderPage();
    await validateUploaded(user);
    const restore = screen.getByRole('button', { name: 'Restore' });
    expect(mocks.restore).toHaveBeenCalledWith({
      source: 'UPLOAD',
      id: 'up-1',
      password: 'pw-1',
      dryRun: true,
      confirmation: undefined,
    });
    expect(restore).toBeEnabled();

    const region = await screen.findByRole('region', { name: 'Report' });
    expect(within(region).getByText('Authentication (users, groups, tenants)')).toBeInTheDocument();
    expect(within(region).getByText('Module registry')).toBeInTheDocument();
    expect(within(region).getByText('Core (audit, fields, file metadata)')).toBeInTheDocument();
    expect(within(region).getByText('Uploaded files')).toBeInTheDocument();
    expect(within(region).getByText('Module tasks')).toBeInTheDocument();
    expect(within(region).getByText('backup 12 → target 14')).toBeInTheDocument();
    expect(within(region).getByText('Rows: 42')).toBeInTheDocument();
    expect(within(region).getByText('Files: 3 · 2 KB')).toBeInTheDocument();
    expect(within(region).getByText('all good')).toBeInTheDocument();
    expect(within(region).getByText('Avatar files are missing')).toBeInTheDocument();
    expect(within(region).getByText('Billing (billing): no endpoint')).toBeInTheDocument();
    expect(within(region).getByText('raw (raw): n/a')).toBeInTheDocument();
    expect(within(region).getByText(/All sessions end after the restore/)).toBeInTheDocument();
    expect(within(region).getByText('Format version 1')).toBeInTheDocument();

    await user.click(within(region).getByRole('button', { name: 'Show tables of Authentication (users, groups, tenants)' }));
    expect(within(region).getByText('users')).toBeInTheDocument();
    expect(within(region).getByText('Skipped columns: legacy_col')).toBeInTheDocument();
    await user.click(within(region).getByRole('button', { name: 'Hide tables of Authentication (users, groups, tenants)' }));

    // changing the password invalidates the previous validation
    await user.type(screen.getByLabelText(/^Backup password/), 'x');
    expect(screen.getByRole('button', { name: 'Restore' })).toBeDisabled();
    expect(screen.getByText(/Validate the file first/)).toBeInTheDocument();
  });

  it('keeps restore locked when the validation fails and explains the error code', async () => {
    mocks.restore.mockResolvedValue(makeJob({ id: 'job-v', type: 'VALIDATE', status: 'QUEUED', currentStep: null, steps: [] }));
    mocks.job.mockResolvedValue(
      makeJob({
        id: 'job-v',
        type: 'VALIDATE',
        status: 'FAILED',
        progress: 30,
        currentStep: null,
        errorCode: 'WRONG_PASSWORD',
        error: 'raw backend text',
      }),
    );
    const user = userEvent.setup();
    renderPage();
    await uploadEncryptedFile(user);
    await user.type(screen.getByLabelText(/^Backup password/), 'bad');
    await user.click(screen.getByRole('button', { name: 'Validate (simulation)' }));
    expect(await screen.findByText('Wrong password. Check it and try again.')).toBeInTheDocument();
    expect(screen.queryByText('raw backend text')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Restore' })).toBeDisabled();
  });

  it('reports a validation request rejected by the server', async () => {
    mocks.restore.mockRejectedValue(httpError(409, { detail: 'Another job is running' }));
    const user = userEvent.setup();
    renderPage();
    await uploadEncryptedFile(user);
    await user.type(screen.getByLabelText(/^Backup password/), 'pw');
    await user.click(screen.getByRole('button', { name: 'Validate (simulation)' }));
    expect(await screen.findByText('Another job is running')).toBeInTheDocument();
  });

  it('warns that restore cannot be undone and unlocks only for the exact phrase (case and spaces)', async () => {
    const user = userEvent.setup();
    renderPage();
    await validateUploaded(user);
    const { dialog, field } = await openConfirm(user);
    expect(within(dialog).getByText('This action cannot be undone')).toBeInTheDocument();
    expect(within(dialog).getByText(/ALL current data \(users, groups, permissions, tenants, modules and settings\)/)).toBeInTheDocument();
    expect(within(dialog).getByText('prod.zip.enc')).toBeInTheDocument();
    const confirmButton = within(dialog).getByRole('button', { name: 'Restore now' });
    expect(confirmButton).toBeDisabled();

    for (const attempt of ['RESTORE', 'restore backup', 'Restore Backup', 'RESTORE  BACKUP', ' RESTORE BACKUP', 'RESTORE BACKUP ']) {
      await user.clear(field);
      await user.type(field, attempt);
      expect(field).toHaveValue(attempt);
      expect(confirmButton).toBeDisabled();
      expect(within(dialog).getByText('The text does not match the confirmation phrase.')).toBeInTheDocument();
    }

    await user.clear(field);
    await user.type(field, PHRASE);
    expect(confirmButton).toBeEnabled();
    expect(within(dialog).queryByText('The text does not match the confirmation phrase.')).not.toBeInTheDocument();
    expect(mocks.restore).toHaveBeenCalledTimes(1);
  });

  it('never confirms with Enter, even with the right phrase', async () => {
    const user = userEvent.setup();
    renderPage();
    await validateUploaded(user);
    const { dialog, field } = await openConfirm(user);
    await user.type(field, 'RESTORE{Enter}');
    expect(fireEvent.keyDown(field, { key: 'Enter' })).toBe(false);
    expect(fireEvent.keyDown(field, { key: 'a' })).toBe(true);
    await user.clear(field);
    await user.type(field, `${PHRASE}{Enter}`);
    expect(within(dialog).getByRole('button', { name: 'Restore now' })).toBeEnabled();
    expect(mocks.restore).toHaveBeenCalledTimes(1);
    expect(screen.getByRole('dialog', { name: 'Confirm restore' })).toBeInTheDocument();
  });

  it('restores after the exact phrase and asks for a new login', async () => {
    const user = userEvent.setup();
    const view = renderPage();
    await validateUploaded(user);
    mockRestoreSucceeds();
    const first = await openConfirm(user);
    await user.type(first.field, PHRASE);

    // cancelling resets the typed phrase
    await user.click(within(first.dialog).getByRole('button', { name: 'Cancel' }));
    await waitFor(() => expect(screen.queryByRole('dialog', { name: 'Confirm restore' })).not.toBeInTheDocument());
    const again = await openConfirm(user);
    expect(again.field).toHaveValue('');
    await user.type(again.field, PHRASE);
    await user.click(within(again.dialog).getByRole('button', { name: 'Restore now' }));

    await waitFor(() =>
      expect(mocks.restore).toHaveBeenLastCalledWith({
        source: 'UPLOAD',
        id: 'up-1',
        password: 'pw-1',
        dryRun: false,
        confirmation: 'RESTORE',
      }),
    );

    const done = await screen.findByRole('dialog', { name: 'Restore finished' });
    expect(within(done).getByText(/sign in again with the credentials stored in the backup/)).toBeInTheDocument();
    await user.click(within(done).getByRole('button', { name: 'Go to login' }));
    await waitFor(() => expect(view.auth.logout).toHaveBeenCalled());
    expect(await screen.findByText('login screen')).toBeInTheDocument();
  });

  it('still goes to the login when the logout call fails', async () => {
    const user = userEvent.setup();
    const auth = authValue(makeMe({ root: true }), {
      logout: vi.fn(async () => {
        throw new Error('token already invalid');
      }),
    });
    renderUi(
      <Routes>
        <Route path="/settings" element={<SettingsPage />} />
        <Route path="/login" element={<div>login screen</div>} />
      </Routes>,
      { auth, route: '/settings' },
    );
    await validateUploaded(user);
    mockRestoreSucceeds();
    const { dialog, field } = await openConfirm(user);
    await user.type(field, PHRASE);
    await user.click(within(dialog).getByRole('button', { name: 'Restore now' }));
    const done = await screen.findByRole('dialog', { name: 'Restore finished' });
    await user.click(within(done).getByRole('button', { name: 'Go to login' }));
    expect(await screen.findByText('login screen')).toBeInTheDocument();
  });

  it('does not show the post-restore dialog when the report does not invalidate sessions', async () => {
    const user = userEvent.setup();
    renderPage();
    await validateUploaded(user);
    mockRestoreSucceeds(false);
    const { dialog, field } = await openConfirm(user);
    await user.type(field, PHRASE);
    await user.click(within(dialog).getByRole('button', { name: 'Restore now' }));
    await waitFor(() => expect(mocks.restore).toHaveBeenCalledTimes(2));
    await waitFor(() => expect(mocks.job).toHaveBeenCalledWith('job-r'));
    expect(await screen.findByRole('heading', { name: 'Restore' })).toBeInTheDocument();
    expect(screen.queryByRole('dialog', { name: 'Restore finished' })).not.toBeInTheDocument();
  });

  it('reports a restore rejected by the server', async () => {
    const user = userEvent.setup();
    renderPage();
    await validateUploaded(user);
    mocks.restore.mockRejectedValueOnce(httpError(400, { detail: 'Confirmation is wrong' }));
    const { dialog, field } = await openConfirm(user);
    await user.type(field, PHRASE);
    await user.click(within(dialog).getByRole('button', { name: 'Restore now' }));
    expect(await screen.findByText('Confirmation is wrong')).toBeInTheDocument();
  });
});

describe('job progress and recent operations', () => {
  it('resumes a running job, shows each step status and downloads the result only after the warning', async () => {
    mocks.jobs.mockResolvedValue([makeJob()]);
    mocks.job
      .mockResolvedValueOnce(makeJob())
      .mockResolvedValue(makeJob({ status: 'SUCCEEDED', progress: 100, currentStep: null, backupId: 'bk-9', steps: [] }));
    mocks.downloadTicket.mockResolvedValue({ url: '/dl', expiresAt: 'x' });
    const downloads = spyDownloads();
    const user = userEvent.setup();
    renderPage();

    expect(await screen.findByText('Exporting core data — 45%')).toBeInTheDocument();
    expect(screen.getByRole('progressbar', { name: 'Operation progress' })).toBeInTheDocument();
    const steps = screen.getByRole('list', { name: 'Steps' });
    for (const label of ['Done', 'Warning', 'Failed', 'Running', 'Skipped', 'Pending']) {
      expect(within(steps).getByText(label)).toBeInTheDocument();
    }
    expect(within(steps).getByText('slow table')).toBeInTheDocument();
    expect(within(steps).getAllByRole('listitem').filter((li) => li.getAttribute('aria-current') === 'step')).toHaveLength(1);
    expect(screen.getAllByText('Running').length).toBeGreaterThan(0);
    expect(screen.getByRole('button', { name: 'Download backup' })).toBeDisabled();

    expect(await screen.findByText('Backup created', {}, { timeout: 5000 })).toBeInTheDocument();
    expect(mocks.job.mock.calls.length).toBeGreaterThan(1);
    // A resumed job was not started by "Download backup": nothing is downloaded on its own.
    expect(mocks.downloadTicket).not.toHaveBeenCalled();
    await user.click(screen.getByRole('button', { name: 'Download this backup' }));
    const warning = await screen.findByRole('dialog', { name: 'Before downloading the backup' });
    await user.click(within(warning).getByRole('button', { name: 'I understand, download' }));
    await waitFor(() => expect(mocks.downloadTicket).toHaveBeenCalledWith('bk-9'));
    await waitFor(() => expect(downloads.clicked).toEqual(['/dl']));
    downloads.restore();
  });

  it('lists recent jobs and selects one to see its error', async () => {
    mocks.jobs.mockResolvedValue([
      makeJob({ id: 'j-fail', type: 'RESTORE', status: 'FAILED', requestedBy: null, errorCode: 'SCHEMA_TOO_NEW', progress: 10, currentStep: null, steps: [] }),
      makeJob({ id: 'j-raw', type: 'VALIDATE', status: 'FAILED', error: 'Something odd happened', errorCode: null, currentStep: null, steps: [] }),
      makeJob({ id: 'j-ok', type: 'EXPORT', status: 'SUCCEEDED', backupId: null, report, currentStep: null, steps: [] }),
    ]);
    mocks.job.mockImplementation(async (id: string) => {
      const found = (await mocks.jobs()).find((j: BackupJob) => j.id === id);
      return found;
    });
    const user = userEvent.setup();
    renderPage();
    await user.click(await screen.findByRole('button', { name: 'View details of Restore (Failed)' }));
    expect(
      await screen.findByText('The backup comes from a newer version of the platform. Update this instance first.'),
    ).toBeInTheDocument();
    expect(screen.getByText('The operation failed')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'View details of Validation (simulation) (Failed)' }));
    expect(await screen.findByText('Something odd happened')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'View details of Backup (Succeeded)' }));
    expect(await screen.findByRole('region', { name: 'Report' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Download this backup' })).not.toBeInTheDocument();
  });

  it('does not offer a download of a finished backup without BACKUP_EXPORT, and shows a list error', async () => {
    mocks.jobs.mockResolvedValue([makeJob({ id: 'j-ok', type: 'EXPORT', status: 'SUCCEEDED', backupId: 'bk-3', currentStep: null, steps: [] })]);
    mocks.job.mockResolvedValue(makeJob({ id: 'j-ok', type: 'EXPORT', status: 'SUCCEEDED', backupId: 'bk-3', currentStep: null, steps: [] }));
    const user = userEvent.setup();
    const view = renderPage(makeMe({ permissions: [P.BACKUP_IMPORT] }));
    await user.click(await screen.findByRole('button', { name: 'View details of Backup (Succeeded)' }));
    expect(await screen.findByText('Backup created')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Download this backup' })).not.toBeInTheDocument();
    view.unmount();

    mocks.jobs.mockRejectedValue(httpError(500));
    renderPage();
    expect(await screen.findByText('Could not load the recent operations.')).toBeInTheDocument();
  });
});
