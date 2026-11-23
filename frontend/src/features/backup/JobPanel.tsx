import type { ReactNode } from 'react';
import { Alert, Badge, Button, Card, Group, Loader, Progress, Stack, Text, Title } from '@mantine/core';
import {
  IconAlertTriangle,
  IconCircleCheck,
  IconCircleDashed,
  IconCircleX,
  IconDownload,
  IconPlayerSkipForward,
} from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import type { BackupJob, BackupStep, BackupStepStatus } from '../../api/backup';
import { RelativeTime } from '../../components/RelativeTime';
import { useConfirmedDownload } from './backupQueries';
import { BackupReportView } from './BackupReportView';
import { isJobActive, jobErrorMessage, jobStatusColor, stepStatusColor } from './backupUtils';

function stepIcon(status: BackupStepStatus): ReactNode {
  switch (status) {
    case 'PENDING':
      return <IconCircleDashed size={18} aria-hidden />;
    case 'RUNNING':
      return <Loader size={16} aria-hidden />;
    case 'DONE':
      return <IconCircleCheck size={18} color="var(--mantine-color-teal-6)" aria-hidden />;
    case 'WARNING':
      return <IconAlertTriangle size={18} color="var(--mantine-color-yellow-7)" aria-hidden />;
    case 'FAILED':
      return <IconCircleX size={18} color="var(--mantine-color-red-6)" aria-hidden />;
    case 'SKIPPED':
      return <IconPlayerSkipForward size={18} aria-hidden />;
    default: {
      const exhaustive: never = status;
      return exhaustive;
    }
  }
}

function StepRow({ step, current }: { step: BackupStep; current: boolean }) {
  const { t } = useTranslation('backup');
  return (
    <li aria-current={current ? 'step' : undefined} style={{ listStyle: 'none' }}>
      <Group gap="sm" wrap="nowrap" align="flex-start">
        <span style={{ width: 20, display: 'inline-flex', justifyContent: 'center', paddingTop: 2 }}>{stepIcon(step.status)}</span>
        <div style={{ flex: 1 }}>
          <Group gap="xs">
            <Text size="sm" fw={current ? 700 : 400}>
              {t(`steps.${step.key}`)}
            </Text>
            <Badge size="xs" variant="light" color={stepStatusColor(step.status)}>
              {t(`stepStatus.${step.status}`)}
            </Badge>
          </Group>
          {step.detail && (
            <Text size="xs" c="dimmed">
              {step.detail}
            </Text>
          )}
        </div>
      </Group>
    </li>
  );
}

export function JobPanel({ job, canExport }: { job: BackupJob; canExport: boolean }) {
  const { t } = useTranslation(['backup', 'common']);
  const download = useConfirmedDownload(t);
  const active = isJobActive(job);
  const errorText = job.status === 'FAILED' ? jobErrorMessage(job, t) : null;
  const progress = Math.max(0, Math.min(100, Math.round(job.progress)));

  return (
    <Card padding="lg">
      <Stack gap="md">
        <Group justify="space-between" align="flex-start">
          <div>
            <Title order={4}>{t(`backup:jobType.${job.type}`)}</Title>
            <Text size="xs" c="dimmed">
              {t('backup:job.startedBy', { user: job.requestedBy ?? t('backup:job.unknownUser') })} ·{' '}
              <RelativeTime value={job.createdAt} size="xs" />
            </Text>
          </div>
          <Badge size="lg" variant="light" color={jobStatusColor(job.status)}>
            {t(`backup:jobStatus.${job.status}`)}
          </Badge>
        </Group>

        <div role="status" aria-live="polite">
          <Text size="sm" mb={4}>
            {job.currentStep && active
              ? t('backup:job.currentStep', { step: t(`backup:steps.${job.currentStep}`), percent: progress })
              : t('backup:job.progress', { percent: progress })}
          </Text>
          <Progress
            value={progress}
            animated={active}
            color={job.status === 'FAILED' ? 'red' : job.status === 'SUCCEEDED' ? 'teal' : 'blue'}
            aria-label={t('backup:job.progressLabel')}
          />
        </div>

        {job.steps.length > 0 && (
          <ol aria-label={t('backup:job.steps')} style={{ margin: 0, padding: 0, display: 'grid', gap: 8 }}>
            {job.steps.map((s) => (
              <StepRow key={s.key} step={s} current={s.key === job.currentStep && active} />
            ))}
          </ol>
        )}

        {errorText && (
          <Alert color="red" icon={<IconAlertTriangle size={18} />} title={t('backup:job.failed')} role="alert">
            {errorText}
          </Alert>
        )}

        {job.type === 'EXPORT' && job.status === 'SUCCEEDED' && job.backupId && (
          <Alert color="teal" title={t('backup:job.exportDone')}>
            <Text size="sm" mb={canExport ? 'xs' : undefined}>
              {t('backup:job.exportDoneHint')}
            </Text>
            {canExport && (
              <Button
                size="xs"
                leftSection={<IconDownload size={14} />}
                onClick={() => download.request(job.backupId as string)}
                loading={download.isPending}
              >
                {t('backup:job.download')}
              </Button>
            )}
          </Alert>
        )}

        {job.report && <BackupReportView report={job.report} />}
      </Stack>
    </Card>
  );
}
