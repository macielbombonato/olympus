import { useState } from 'react';
import {
  Alert,
  Button,
  Card,
  Checkbox,
  Group,
  List,
  Modal,
  PasswordInput,
  Stack,
  Switch,
  Text,
  ThemeIcon,
  Title,
} from '@mantine/core';
import { useMutation } from '@tanstack/react-query';
import { IconAlertTriangle, IconDownload, IconLock, IconShieldLock } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { backupApi, type BackupJob, type BackupOverview } from '../../api/backup';
import { notifySuccess } from '../../lib/notify';
import { notifyBackupError } from './backupQueries';

/** Everything a full backup carries; mirrors the service allowlists (docs/backup-restore.md §1). */
export const BACKUP_CONTENT_KEYS = [
  'users',
  'groups',
  'permissions',
  'tenants',
  'customFields',
  'modules',
  'audit',
  'files',
  'moduleData',
] as const;

export function BackupContentsList() {
  const { t } = useTranslation('backup');
  return (
    <div>
      <Text size="sm" fw={600} mb={4}>
        {t('download.contentsTitle')}
      </Text>
      <List size="sm" spacing={2} aria-label={t('download.contentsTitle')}>
        {BACKUP_CONTENT_KEYS.map((key) => (
          <List.Item key={key}>{t(`download.contents.${key}`)}</List.Item>
        ))}
      </List>
    </div>
  );
}

/** Shown before anything heavy starts: generating and downloading a full backup loads the whole platform. */
export function InstabilityWarning() {
  const { t } = useTranslation('backup');
  return (
    <Alert color="orange" icon={<IconAlertTriangle size={18} />} title={t('download.warningTitle')} role="alert">
      <Stack gap={6}>
        <Text size="sm">{t('download.warningText')}</Text>
        <Text size="sm" fw={600}>
          {t('download.warningAdvice')}
        </Text>
      </Stack>
    </Alert>
  );
}

function BackupOptionsForm({
  overview,
  busy,
  onCancel,
  onStarted,
}: {
  overview: BackupOverview;
  busy: boolean;
  onCancel: () => void;
  onStarted: (job: BackupJob) => void;
}) {
  const { t } = useTranslation(['backup', 'common']);
  const [includeFiles, setIncludeFiles] = useState(true);
  const [includeModules, setIncludeModules] = useState(true);
  const [password, setPassword] = useState('');
  const [confirm, setConfirm] = useState('');
  const [acknowledged, setAcknowledged] = useState(false);

  const encrypt = password.length > 0;
  const tooShort = encrypt && password.length < overview.minPasswordLength;
  const mismatch = confirm !== password;

  const create = useMutation({
    mutationFn: () => backupApi.create({ password: encrypt ? password : undefined, includeFiles, includeModules }),
    onSuccess: (job) => {
      notifySuccess(t('backup:download.started'));
      onStarted(job);
    },
    onError: (e) => notifyBackupError(e, t),
  });

  const canSubmit = !busy && !create.isPending && !mismatch && (encrypt ? !tooShort : acknowledged);

  return (
    <Stack gap="md">
      <Switch
        checked={includeFiles}
        onChange={(e) => setIncludeFiles(e.currentTarget.checked)}
        label={t('backup:create.includeFiles')}
        description={t('backup:create.includeFilesHint')}
      />
      <Switch
        checked={includeModules}
        onChange={(e) => setIncludeModules(e.currentTarget.checked)}
        label={t('backup:create.includeModules')}
        description={t('backup:create.includeModulesHint')}
      />
      <Alert color="orange" icon={<IconShieldLock size={18} />} title={t('backup:create.encryptionTitle')}>
        <Text size="sm">{t('backup:create.encryptionWarning')}</Text>
      </Alert>
      <PasswordInput
        label={t('backup:create.password')}
        description={t('backup:create.passwordHint', { min: overview.minPasswordLength })}
        value={password}
        onChange={(e) => setPassword(e.currentTarget.value)}
        error={tooShort ? t('backup:create.passwordTooShort', { min: overview.minPasswordLength }) : undefined}
        autoComplete="new-password"
        data-autofocus
      />
      <PasswordInput
        label={t('backup:create.passwordConfirm')}
        value={confirm}
        onChange={(e) => setConfirm(e.currentTarget.value)}
        error={mismatch && confirm.length > 0 ? t('backup:create.passwordMismatch') : undefined}
        autoComplete="new-password"
      />
      <Text size="sm" c="dimmed">
        {t('backup:create.passwordUnrecoverable')}
      </Text>
      {!encrypt && (
        <Checkbox
          checked={acknowledged}
          onChange={(e) => setAcknowledged(e.currentTarget.checked)}
          label={t('backup:create.acknowledge')}
        />
      )}
      <Group justify="flex-end">
        <Button variant="default" onClick={onCancel}>
          {t('common:actions.cancel')}
        </Button>
        <Button
          leftSection={<IconDownload size={16} />}
          onClick={() => create.mutate()}
          disabled={!canSubmit}
          loading={create.isPending}
        >
          {t('backup:download.submit')}
        </Button>
      </Group>
    </Stack>
  );
}

type DownloadStep = 'warning' | 'options';

/** Settings → "Download backup": instability warning first, then the options, then generate + automatic download. */
export function DownloadBackupCard({
  overview,
  canExport,
  busy,
  downloading,
  onStarted,
}: {
  overview: BackupOverview;
  canExport: boolean;
  busy: boolean;
  downloading: boolean;
  onStarted: (job: BackupJob) => void;
}) {
  const { t } = useTranslation(['backup', 'common']);
  const [step, setStep] = useState<DownloadStep | null>(null);
  const close = () => setStep(null);

  const body = (current: DownloadStep) => {
    switch (current) {
      case 'warning':
        return (
          <Stack gap="md">
            <InstabilityWarning />
            <BackupContentsList />
            <Group justify="flex-end">
              <Button variant="default" onClick={close} data-autofocus>
                {t('common:actions.cancel')}
              </Button>
              <Button color="orange" onClick={() => setStep('options')}>
                {t('backup:download.warningContinue')}
              </Button>
            </Group>
          </Stack>
        );
      case 'options':
        return (
          <BackupOptionsForm
            overview={overview}
            busy={busy}
            onCancel={close}
            onStarted={(job) => {
              close();
              onStarted(job);
            }}
          />
        );
      default: {
        const exhaustive: never = current;
        return exhaustive;
      }
    }
  };

  return (
    <Card padding="lg" withBorder>
      <Stack gap="md" h="100%">
        <Group gap="sm" wrap="nowrap">
          <ThemeIcon variant="light" size="lg" radius="md" aria-hidden>
            <IconDownload size={20} />
          </ThemeIcon>
          <Title order={4}>{t('backup:download.title')}</Title>
        </Group>
        <Text size="sm" c="dimmed">
          {t('backup:download.description')}
        </Text>
        <BackupContentsList />
        {canExport ? (
          <Stack gap="xs" align="flex-start">
            <Button
              leftSection={<IconDownload size={16} />}
              onClick={() => setStep('warning')}
              disabled={busy}
              loading={downloading}
            >
              {t('backup:download.action')}
            </Button>
            {busy && (
              <Text size="sm" c="dimmed" role="status">
                {t('backup:create.busy')}
              </Text>
            )}
          </Stack>
        ) : (
          <Alert color="gray" icon={<IconLock size={18} />} role="note">
            {t('backup:download.noPermission')}
          </Alert>
        )}
      </Stack>
      <Modal
        opened={step !== null}
        onClose={close}
        title={step === 'options' ? t('backup:download.optionsTitle') : t('backup:download.warningModalTitle')}
        size="lg"
        closeOnClickOutside={false}
      >
        {step && body(step)}
      </Modal>
    </Card>
  );
}
