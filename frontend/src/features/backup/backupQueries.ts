import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import type { TFunction } from 'i18next';
import { backupApi, type BackupJob } from '../../api/backup';
import { qk } from '../../api/queryClient';
import { confirmAction } from '../../components/confirm';
import { notifyError } from '../../lib/notify';
import { backupRequestError, isJobActive, jobRefetchInterval, JOB_POLL_INTERVAL_MS, triggerDownload } from './backupUtils';

export function useBackupOverview() {
  return useQuery({
    queryKey: qk.backupOverview,
    queryFn: backupApi.overview,
    refetchInterval: (query) => (query.state.data?.busy ? 3000 : false),
  });
}

export function useStoredBackups(enabled: boolean) {
  return useQuery({ queryKey: qk.backups, queryFn: backupApi.list, enabled });
}

export function useBackupJobs() {
  return useQuery({
    queryKey: qk.backupJobs,
    queryFn: backupApi.jobs,
    refetchInterval: (query) => (query.state.data?.some((j) => isJobActive(j)) ? JOB_POLL_INTERVAL_MS : false),
  });
}

/** Polls every ~1.5 s while the job is QUEUED/RUNNING. */
export function useBackupJob(id: string | null) {
  return useQuery<BackupJob>({
    queryKey: qk.backupJob(id ?? ''),
    queryFn: () => backupApi.job(id as string),
    enabled: !!id,
    refetchInterval: (query) => jobRefetchInterval(query.state.data),
  });
}

export function useInvalidateBackupQueries() {
  const client = useQueryClient();
  return () =>
    Promise.all([
      client.invalidateQueries({ queryKey: qk.backups }),
      client.invalidateQueries({ queryKey: qk.backupOverview }),
      client.invalidateQueries({ queryKey: qk.backupJobs, exact: true }),
    ]);
}

export function notifyBackupError(error: unknown, t: TFunction) {
  notifyError(new Error(backupRequestError(error, t)));
}

/** Asks for a single-use ticket and hands the URL to the browser's native download. */
export function useDownloadBackup(t: TFunction) {
  return useMutation({
    mutationFn: (id: string) => backupApi.downloadTicket(id),
    onSuccess: (ticket) => triggerDownload(ticket.url),
    onError: (e) => notifyBackupError(e, t),
  });
}

/** Same download, but only after the user acknowledges that it loads the server (instability warning). */
export function useConfirmedDownload(t: TFunction) {
  const download = useDownloadBackup(t);
  const request = (id: string) =>
    confirmAction({
      title: t('backup:download.warningModalTitle'),
      message: `${t('backup:download.warningText')} ${t('backup:download.warningAdvice')}`,
      confirmLabel: t('backup:download.warningDownload'),
      onConfirm: () => download.mutateAsync(id),
    });
  return { request, isPending: download.isPending, variables: download.variables };
}
