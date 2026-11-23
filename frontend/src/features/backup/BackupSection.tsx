import { useEffect, useRef, useState } from 'react';
import { Alert, Button, SimpleGrid, Skeleton, Stack, Text, Title } from '@mantine/core';
import { useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import type { BackupFile, BackupJob } from '../../api/backup';
import { getErrorMessage } from '../../api/errors';
import { qk } from '../../api/queryClient';
import { P } from '../../auth/permissions';
import { useAuth } from '../../auth/useAuth';
import { BackupHelp } from './BackupHelp';
import { BackupModules } from './BackupModules';
import { DownloadBackupCard } from './DownloadBackupCard';
import { JobPanel } from './JobPanel';
import { PostRestoreModal } from './PostRestoreModal';
import { RecentJobs } from './RecentJobs';
import { RestoreActionCard } from './RestoreActionCard';
import { RestoreCard } from './RestoreCard';
import { StoredBackups } from './StoredBackups';
import {
  useBackupJob,
  useBackupJobs,
  useBackupOverview,
  useDownloadBackup,
  useInvalidateBackupQueries,
} from './backupQueries';
import { isJobActive, type RestoreTarget } from './backupUtils';

const RESTORE_SECTION_ID = 'backup-restore';

/** "Backup and restore" section of the Settings page: download (with load warning) and restore (typed confirmation). */
export function BackupSection() {
  const { t } = useTranslation(['backup', 'common']);
  const { hasPermission } = useAuth();
  const queryClient = useQueryClient();
  const invalidate = useInvalidateBackupQueries();
  const canExport = hasPermission(P.BACKUP_EXPORT);
  const canImport = hasPermission(P.BACKUP_IMPORT);

  const overview = useBackupOverview();
  const jobs = useBackupJobs();
  const [selectedJobId, setSelectedJobId] = useState<string | null>(null);
  const [restoreJobId, setRestoreJobId] = useState<string | null>(null);
  const [autoDownloadJobId, setAutoDownloadJobId] = useState<string | null>(null);
  const [restoreTarget, setRestoreTarget] = useState<RestoreTarget | null>(null);
  const restoreRef = useRef<HTMLDivElement>(null);
  const settledRef = useRef<string | null>(null);
  const download = useDownloadBackup(t);

  const runningJob = jobs.data?.find((j) => isJobActive(j));
  useEffect(() => {
    if (!selectedJobId && runningJob) setSelectedJobId(runningJob.id);
  }, [selectedJobId, runningJob]);

  const job = useBackupJob(selectedJobId).data;
  useEffect(() => {
    if (!job || isJobActive(job)) return;
    const marker = `${job.id}:${job.status}`;
    if (settledRef.current === marker) return;
    settledRef.current = marker;
    void invalidate();
  }, [job, invalidate]);

  // "Download backup" = generate, then hand the finished file to the browser once (the user already confirmed).
  const autoJob = useBackupJob(autoDownloadJobId).data;
  const { mutate: startDownload } = download;
  useEffect(() => {
    if (!autoJob || autoJob.id !== autoDownloadJobId || isJobActive(autoJob)) return;
    setAutoDownloadJobId(null);
    if (autoJob.status === 'SUCCEEDED' && autoJob.backupId) startDownload(autoJob.backupId);
  }, [autoJob, autoDownloadJobId, startDownload]);

  const busy = !!overview.data?.busy || !!runningJob || isJobActive(job);
  const sessionEnded =
    !!job && job.id === restoreJobId && job.type === 'RESTORE' && job.status === 'SUCCEEDED' && !!job.report?.sessionInvalidated;

  const onJobStarted = (started: BackupJob, kind?: 'download' | 'validate' | 'restore') => {
    queryClient.setQueryData(qk.backupJob(started.id), started);
    setSelectedJobId(started.id);
    if (kind === 'restore') setRestoreJobId(started.id);
    if (kind === 'download') setAutoDownloadJobId(started.id);
    void invalidate();
  };

  const showRestore = () => {
    restoreRef.current?.scrollIntoView({ behavior: 'smooth', block: 'start' });
    restoreRef.current?.querySelector<HTMLElement>('[role="button"], button, input:not([type="hidden"])')?.focus();
  };

  const onRestoreStored = (file: BackupFile) => {
    setRestoreTarget({
      source: 'STORED',
      id: file.id,
      fileName: file.fileName,
      sizeBytes: file.sizeBytes,
      encrypted: file.encrypted,
    });
    restoreRef.current?.scrollIntoView({ behavior: 'smooth', block: 'start' });
  };

  return (
    <Stack gap="lg" component="section" aria-labelledby="settings-backup-title">
      <div>
        <Title order={3} id="settings-backup-title">
          {t('backup:title')}
        </Title>
        <Text size="sm" c="dimmed">
          {t('backup:subtitle')}
        </Text>
      </div>

      {overview.isLoading && <Skeleton height={160} />}
      {overview.isError && (
        <Alert color="red" title={t('backup:loadError')} role="alert">
          {getErrorMessage(overview.error, t('common:errors.generic'))}
          <div>
            <Button mt="xs" size="xs" variant="light" onClick={() => void overview.refetch()}>
              {t('common:actions.retry')}
            </Button>
          </div>
        </Alert>
      )}

      {overview.data?.storageError && (
        <Alert color="orange" title={t('backup:storageError.title')} role="alert">
          {t('backup:storageError.body', { error: overview.data.storageError })}
        </Alert>
      )}

      {overview.data && (
        <SimpleGrid cols={{ base: 1, md: 2 }} spacing="lg">
          <DownloadBackupCard
            overview={overview.data}
            canExport={canExport}
            busy={busy}
            downloading={download.isPending}
            onStarted={(started) => onJobStarted(started, 'download')}
          />
          <RestoreActionCard canImport={canImport} busy={busy} onStart={showRestore} />
        </SimpleGrid>
      )}

      {selectedJobId && (job ? <JobPanel job={job} canExport={canExport} /> : <Skeleton height={140} />)}

      {overview.data && (
        <>
          <BackupModules overview={overview.data} />
          {canExport && <StoredBackups overview={overview.data} canImport={canImport} onRestore={onRestoreStored} />}
          {canImport && (
            <div ref={restoreRef} id={RESTORE_SECTION_ID}>
              <RestoreCard
                overview={overview.data}
                target={restoreTarget}
                busy={busy}
                onTargetChange={setRestoreTarget}
                onJobStarted={onJobStarted}
              />
            </div>
          )}
        </>
      )}

      <RecentJobs selectedId={selectedJobId} onSelect={setSelectedJobId} />
      <BackupHelp />
      <PostRestoreModal opened={sessionEnded} />
    </Stack>
  );
}
