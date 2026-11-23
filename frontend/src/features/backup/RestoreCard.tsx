import { useRef, useState, type DragEvent, type KeyboardEvent } from 'react';
import {
  Alert,
  Badge,
  Button,
  Card,
  Group,
  Modal,
  PasswordInput,
  Progress,
  Stack,
  Text,
  TextInput,
  Title,
} from '@mantine/core';
import { useMutation } from '@tanstack/react-query';
import { IconAlertTriangle, IconFileZip, IconRestore, IconShieldCheck, IconUpload } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { backupApi, RESTORE_CONFIRMATION, type BackupJob, type BackupOverview } from '../../api/backup';
import { notifyBackupError, useBackupJob } from './backupQueries';
import {
  BACKUP_FILE_ACCEPT,
  formatBytes,
  isJobActive,
  isRestorePhraseConfirmed,
  validationKey,
  type RestoreTarget,
} from './backupUtils';

const ACCEPTED_EXTENSIONS = BACKUP_FILE_ACCEPT.split(',');

function hasAcceptedExtension(name: string): boolean {
  const lower = name.toLowerCase();
  return ACCEPTED_EXTENSIONS.some((ext) => lower.endsWith(ext));
}

function DropArea({
  disabled,
  onFile,
}: {
  disabled: boolean;
  onFile: (file: File) => void;
}) {
  const { t } = useTranslation('backup');
  const inputRef = useRef<HTMLInputElement>(null);
  const [dragging, setDragging] = useState(false);

  const open = () => {
    if (!disabled) inputRef.current?.click();
  };
  const onKeyDown = (e: KeyboardEvent<HTMLDivElement>) => {
    if (e.key === 'Enter' || e.key === ' ') {
      e.preventDefault();
      open();
    }
  };
  const onDrop = (e: DragEvent<HTMLDivElement>) => {
    e.preventDefault();
    setDragging(false);
    const file = e.dataTransfer.files[0];
    if (file && !disabled) onFile(file);
  };

  return (
    <>
      <div
        role="button"
        tabIndex={disabled ? -1 : 0}
        aria-disabled={disabled}
        aria-label={t('restore.dropAria')}
        onClick={open}
        onKeyDown={onKeyDown}
        onDragOver={(e) => {
          e.preventDefault();
          setDragging(true);
        }}
        onDragLeave={() => setDragging(false)}
        onDrop={onDrop}
        style={{
          border: `2px dashed var(--mantine-color-${dragging ? 'blue-6' : 'gray-5'})`,
          borderRadius: 'var(--mantine-radius-md)',
          padding: 'var(--mantine-spacing-xl)',
          textAlign: 'center',
          cursor: disabled ? 'not-allowed' : 'pointer',
          opacity: disabled ? 0.6 : 1,
          background: dragging ? 'var(--mantine-color-blue-light)' : undefined,
        }}
      >
        <Stack gap={4} align="center">
          <IconUpload size={32} stroke={1.5} aria-hidden />
          <Text fw={600}>{t('restore.dropTitle')}</Text>
          <Text size="sm" c="dimmed">
            {t('restore.dropHint')}
          </Text>
        </Stack>
      </div>
      <input
        ref={inputRef}
        type="file"
        accept={BACKUP_FILE_ACCEPT}
        hidden
        data-testid="backup-file-input"
        aria-label={t('restore.fileInput')}
        onChange={(e) => {
          const file = e.currentTarget.files?.[0];
          e.currentTarget.value = '';
          if (file) onFile(file);
        }}
      />
    </>
  );
}

export function RestoreCard({
  overview,
  target,
  busy,
  onTargetChange,
  onJobStarted,
}: {
  overview: BackupOverview;
  target: RestoreTarget | null;
  busy: boolean;
  onTargetChange: (target: RestoreTarget | null) => void;
  onJobStarted: (job: BackupJob, kind: 'validate' | 'restore') => void;
}) {
  const { t } = useTranslation(['backup', 'common']);
  const [progress, setProgress] = useState(0);
  const [fileError, setFileError] = useState<string | null>(null);
  const [password, setPassword] = useState('');
  const [validation, setValidation] = useState<{ key: string; jobId: string } | null>(null);
  const [confirmOpen, setConfirmOpen] = useState(false);
  const [typed, setTyped] = useState('');
  const phrase = t('backup:restore.confirmPhrase');
  const confirmed = isRestorePhraseConfirmed(typed, phrase);

  const validationJob = useBackupJob(validation?.jobId ?? null).data;
  const currentKey = target ? validationKey(target, password) : null;
  const validated = !!validation && validation.key === currentKey && validationJob?.status === 'SUCCEEDED';
  const validating = !!validationJob && validation?.key === currentKey && isJobActive(validationJob);
  const passwordMissing = !!target?.encrypted && password.length === 0;

  const upload = useMutation({
    mutationFn: (file: File) => {
      setProgress(0);
      return backupApi.upload(file, setProgress);
    },
    onSuccess: (up) => {
      setPassword('');
      setValidation(null);
      onTargetChange({
        source: 'UPLOAD',
        id: up.uploadId,
        fileName: up.fileName,
        sizeBytes: up.sizeBytes,
        encrypted: up.encrypted,
      });
    },
    onError: (e) => notifyBackupError(e, t),
  });

  const discard = useMutation({
    mutationFn: async (current: RestoreTarget) => {
      if (current.source === 'UPLOAD') await backupApi.removeUpload(current.id);
    },
    onSuccess: () => {
      setPassword('');
      setValidation(null);
      onTargetChange(null);
    },
    onError: (e) => notifyBackupError(e, t),
  });

  const request = (current: RestoreTarget, dryRun: boolean) =>
    backupApi.restore({
      source: current.source,
      id: current.id,
      password: current.encrypted ? password : undefined,
      dryRun,
      confirmation: dryRun ? undefined : RESTORE_CONFIRMATION,
    });

  const validate = useMutation({
    mutationFn: (current: RestoreTarget) => request(current, true),
    onSuccess: (job, current) => {
      setValidation({ key: validationKey(current, password), jobId: job.id });
      onJobStarted(job, 'validate');
    },
    onError: (e) => notifyBackupError(e, t),
  });

  const restore = useMutation({
    mutationFn: (current: RestoreTarget) => request(current, false),
    onSuccess: (job) => {
      closeConfirm();
      onJobStarted(job, 'restore');
    },
    onError: (e) => notifyBackupError(e, t),
  });

  function closeConfirm() {
    setConfirmOpen(false);
    setTyped('');
  }

  const handleFile = (file: File) => {
    setFileError(null);
    if (!hasAcceptedExtension(file.name)) {
      setFileError(t('backup:restore.invalidExtension'));
      return;
    }
    if (file.size > overview.maxUploadBytes) {
      setFileError(
        t('backup:restore.tooLarge', { size: formatBytes(file.size), max: formatBytes(overview.maxUploadBytes) }),
      );
      return;
    }
    upload.mutate(file);
  };

  const uploadPercent = Math.round(progress);

  return (
    <Card padding="lg">
      <Stack gap="md">
        <div>
          <Title order={4}>{t('backup:restore.title')}</Title>
          <Text size="sm" c="dimmed">
            {t('backup:restore.description')}
          </Text>
        </div>
        <Alert color="red" icon={<IconAlertTriangle size={18} />} title={t('backup:restore.warningTitle')}>
          <Text size="sm">{t('backup:restore.warning')}</Text>
        </Alert>

        {!target && (
          <>
            <DropArea disabled={upload.isPending || busy} onFile={handleFile} />
            <Text size="xs" c="dimmed">
              {t('backup:restore.limit', { max: formatBytes(overview.maxUploadBytes) })}
            </Text>
          </>
        )}

        {fileError && (
          <Alert color="red" role="alert">
            {fileError}
          </Alert>
        )}

        {upload.isPending && (
          <div role="status" aria-live="polite">
            <Text size="sm" mb={4}>
              {t('backup:restore.uploading', { percent: uploadPercent })}
            </Text>
            <Progress value={uploadPercent} animated aria-label={t('backup:restore.uploadProgress')} />
          </div>
        )}

        {target && (
          <Stack gap="sm">
            <Group justify="space-between" wrap="nowrap" align="flex-start">
              <Group gap="sm" wrap="nowrap" style={{ minWidth: 0 }}>
                <IconFileZip size={28} stroke={1.5} aria-hidden />
                <div style={{ minWidth: 0 }}>
                  <Text fw={600} ff="monospace" truncate>
                    {target.fileName}
                  </Text>
                  <Group gap={6}>
                    <Text size="xs" c="dimmed">
                      {formatBytes(target.sizeBytes)} ·{' '}
                      {target.source === 'UPLOAD' ? t('backup:restore.sourceUpload') : t('backup:restore.sourceStored')}
                    </Text>
                    <Badge size="sm" variant="light" color={target.encrypted ? 'teal' : 'orange'}>
                      {target.encrypted ? t('backup:stored.encrypted') : t('backup:stored.notEncrypted')}
                    </Badge>
                  </Group>
                </div>
              </Group>
              <Button
                variant="subtle"
                color="red"
                size="xs"
                onClick={() => discard.mutate(target)}
                loading={discard.isPending}
                disabled={validating || busy}
              >
                {t('backup:restore.remove')}
              </Button>
            </Group>

            {target.encrypted && (
              <PasswordInput
                label={t('backup:restore.password')}
                description={t('backup:restore.passwordHint')}
                value={password}
                onChange={(e) => setPassword(e.currentTarget.value)}
                autoComplete="off"
              />
            )}

            <Group>
              <Button
                variant="light"
                leftSection={<IconShieldCheck size={16} />}
                onClick={() => validate.mutate(target)}
                loading={validate.isPending}
                disabled={busy || passwordMissing}
              >
                {t('backup:restore.validate')}
              </Button>
              <Button
                color="red"
                leftSection={<IconRestore size={16} />}
                onClick={() => setConfirmOpen(true)}
                disabled={busy || !validated}
              >
                {t('backup:restore.restore')}
              </Button>
            </Group>
            <div role="status" aria-live="polite">
              {validated ? (
                <Text size="sm" c="teal.8" fw={500}>
                  {t('backup:restore.validated')}
                </Text>
              ) : (
                <Text size="sm" c="dimmed">
                  {t('backup:restore.validateFirst')}
                </Text>
              )}
            </div>
          </Stack>
        )}
      </Stack>

      <Modal
        opened={confirmOpen}
        onClose={closeConfirm}
        title={t('backup:restore.confirmTitle')}
        closeOnClickOutside={false}
        size="lg"
      >
        <Stack gap="md">
          <Alert color="red" icon={<IconAlertTriangle size={18} />} title={t('backup:restore.confirmIrreversible')} role="alert">
            <Stack gap={6}>
              <Text size="sm">{t('backup:restore.confirmMessage')}</Text>
              {target && (
                <Text size="sm">
                  {t('backup:restore.confirmFile')}{' '}
                  <Text span ff="monospace" fw={600}>
                    {target.fileName}
                  </Text>
                </Text>
              )}
            </Stack>
          </Alert>
          <TextInput
            label={t('backup:restore.confirmLabel', { phrase })}
            description={t('backup:restore.confirmHint')}
            value={typed}
            onChange={(e) => setTyped(e.currentTarget.value)}
            onKeyDown={(e) => {
              // No keyboard shortcut confirms a destructive restore: only the button does.
              if (e.key === 'Enter') e.preventDefault();
            }}
            error={typed.length > 0 && !confirmed ? t('backup:restore.confirmMismatch') : undefined}
            autoComplete="off"
            autoCorrect="off"
            autoCapitalize="off"
            spellCheck={false}
            data-autofocus
          />
          <Group justify="flex-end">
            <Button variant="default" onClick={closeConfirm}>
              {t('common:actions.cancel')}
            </Button>
            <Button
              color="red"
              onClick={() => target && confirmed && restore.mutate(target)}
              disabled={!confirmed}
              loading={restore.isPending}
            >
              {t('backup:restore.confirmButton')}
            </Button>
          </Group>
        </Stack>
      </Modal>
    </Card>
  );
}
