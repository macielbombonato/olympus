// @vitest-environment jsdom
import { fireEvent, screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { deploymentsApi } from '../../api/deployments';
import type { ModuleDeployment } from '../../api/types';
import { renderUi } from '../../test/mb-cov/render';
import { HostedModulesSection } from './HostedModulesSection';

vi.mock('../../api/deployments', () => ({
  deploymentsApi: {
    status: vi.fn(),
    list: vi.fn(),
    deployGit: vi.fn(),
    deployZip: vi.fn(),
    updateGit: vi.fn(),
    start: vi.fn(),
    stop: vi.fn(),
    uninstall: vi.fn(),
    logs: vi.fn(),
    syncRegister: vi.fn(),
  },
}));

const sampleDeployment: ModuleDeployment = {
  id: 'd-1',
  slug: 'kso-fy27',
  sourceType: 'GIT',
  gitUrl: 'https://github.com/org/olympus-kso-fy27.git',
  gitRef: 'main',
  archiveName: null,
  baseUrl: 'http://kso-fy27-module:8092',
  moduleId: null,
  status: 'RUNNING',
  lastJobId: 'job-1',
  lastError: null,
  containers: [],
  createdAt: '2026-12-15T12:00:00Z',
  updatedAt: '2026-12-15T12:00:00Z',
  createdBy: 'rootuser',
  updatedBy: 'rootuser',
};

describe('HostedModulesSection', () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it('shows disabled banner when deployer is not enabled', async () => {
    vi.mocked(deploymentsApi.status).mockResolvedValue({ enabled: false, reachable: false, message: null });
    renderUi(
      <HostedModulesSection installModalOpen={false} onOpenInstall={vi.fn()} onCloseInstall={vi.fn()} />,
    );
    expect(await screen.findByText(/deployer is not enabled/i)).toBeInTheDocument();
  });

  it('renders hosted modules and supports stop, logs, sync and uninstall with purge confirmation', async () => {
    vi.mocked(deploymentsApi.status).mockResolvedValue({ enabled: true, reachable: true, message: null });
    vi.mocked(deploymentsApi.list).mockResolvedValue([sampleDeployment]);
    vi.mocked(deploymentsApi.stop).mockResolvedValue({ ...sampleDeployment, status: 'STOPPED' });
    vi.mocked(deploymentsApi.logs).mockResolvedValue({
      slug: 'kso-fy27',
      source: 'job',
      status: 'SUCCEEDED',
      jobId: 'job-1',
      error: null,
      logs: 'build succeeded',
    });
    vi.mocked(deploymentsApi.syncRegister).mockResolvedValue({ id: 'm-1', name: 'KSO FY27' } as never);
    vi.mocked(deploymentsApi.uninstall).mockResolvedValue(undefined);

    renderUi(
      <HostedModulesSection installModalOpen={false} onOpenInstall={vi.fn()} onCloseInstall={vi.fn()} />,
    );

    expect(await screen.findByText('kso-fy27')).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: /stop/i }));
    await waitFor(() => expect(deploymentsApi.stop).toHaveBeenCalledWith('kso-fy27'));

    fireEvent.click(screen.getByRole('button', { name: /register in olympus/i }));
    await waitFor(() => expect(deploymentsApi.syncRegister).toHaveBeenCalledWith('kso-fy27'));

    fireEvent.click(screen.getByRole('button', { name: /logs/i }));
    expect(await screen.findByText('build succeeded')).toBeInTheDocument();
    fireEvent.keyDown(document.body, { key: 'Escape' });

    fireEvent.click(screen.getByRole('button', { name: /uninstall/i }));
    const purgeCheckbox = await screen.findByLabelText(/delete docker volumes/i);
    fireEvent.click(purgeCheckbox);

    const confirmButtons = screen.getAllByRole('button', { name: /uninstall/i });
    const modalConfirm = confirmButtons[confirmButtons.length - 1];
    expect(modalConfirm).toBeDisabled();

    fireEvent.change(screen.getByLabelText(/confirm module slug/i), { target: { value: 'kso-fy27' } });
    expect(modalConfirm).not.toBeDisabled();
    fireEvent.click(modalConfirm);

    await waitFor(() =>
      expect(deploymentsApi.uninstall).toHaveBeenCalledWith('kso-fy27', {
        purgeData: true,
        confirm: 'kso-fy27',
        unregister: true,
      }),
    );
  });

  it('submits Git installation from InstallModuleModal', async () => {
    vi.mocked(deploymentsApi.status).mockResolvedValue({ enabled: true, reachable: true, message: null });
    vi.mocked(deploymentsApi.list).mockResolvedValue([]);
    vi.mocked(deploymentsApi.deployGit).mockResolvedValue({ ...sampleDeployment, status: 'INSTALLING' });
    const onClose = vi.fn();

    renderUi(
      <HostedModulesSection installModalOpen onOpenInstall={vi.fn()} onCloseInstall={onClose} />,
    );

    fireEvent.change(await screen.findByLabelText(/module slug/i), { target: { value: 'kso-fy27' } });
    fireEvent.change(screen.getByLabelText(/git https url/i), {
      target: { value: 'https://github.com/org/olympus-kso-fy27.git' },
    });
    fireEvent.click(screen.getByRole('button', { name: /install module/i }));

    await waitFor(() =>
      expect(deploymentsApi.deployGit).toHaveBeenCalledWith(
        expect.objectContaining({
          slug: 'kso-fy27',
          gitUrl: 'https://github.com/org/olympus-kso-fy27.git',
        }),
      ),
    );
  });
});
