import { Badge, Button, Card, Group, Skeleton, Stack, Table, Text, Title } from '@mantine/core';
import { useMutation } from '@tanstack/react-query';
import { IconArchive, IconDownload, IconRestore, IconTrash } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { backupApi, type BackupFile, type BackupOverview } from '../../api/backup';
import { confirmAction } from '../../components/confirm';
import { Empty } from '../../components/Empty';
import { RelativeTime } from '../../components/RelativeTime';
import { notifySuccess } from '../../lib/notify';
import { notifyBackupError, useConfirmedDownload, useInvalidateBackupQueries, useStoredBackups } from './backupQueries';
import { formatBytes } from './backupUtils';

function BackupContents({ file }: { file: BackupFile }) {
  const { t } = useTranslation('backup');
  return (
    <Stack gap={2}>
      <Text size="xs">{file.includesFiles ? t('stored.filesIncluded') : t('stored.filesNotIncluded')}</Text>
      {file.modulesIncluded.length > 0 && (
        <Text size="xs">{t('stored.modulesIncluded', { modules: file.modulesIncluded.join(', ') })}</Text>
      )}
      {file.modulesSkipped.length > 0 && (
        <Text size="xs" c="orange">
          {t('stored.modulesSkipped', { modules: file.modulesSkipped.map((m) => m.name ?? m.key).join(', ') })}
        </Text>
      )}
      {file.warnings.map((w) => (
        <Text key={w} size="xs" c="orange">
          {t('stored.warning', { warning: w })}
        </Text>
      ))}
    </Stack>
  );
}

export function StoredBackups({
  overview,
  canImport,
  onRestore,
}: {
  overview: BackupOverview;
  canImport: boolean;
  onRestore: (file: BackupFile) => void;
}) {
  const { t } = useTranslation(['backup', 'common']);
  const { data, isLoading, isError } = useStoredBackups(true);
  const invalidate = useInvalidateBackupQueries();
  const download = useConfirmedDownload(t);
  const remove = useMutation({
    mutationFn: (id: string) => backupApi.remove(id),
    onSuccess: () => {
      notifySuccess(t('backup:stored.deleted'));
      void invalidate();
    },
    onError: (e) => notifyBackupError(e, t),
  });

  const confirmDelete = (file: BackupFile) =>
    confirmAction({
      title: t('backup:stored.deleteTitle'),
      message: t('backup:stored.deleteMessage', { name: file.fileName }),
      confirmLabel: t('common:actions.delete'),
      danger: true,
      onConfirm: () => remove.mutateAsync(file.id),
    });

  return (
    <Card padding="lg">
      <Stack gap="sm">
        <div>
          <Title order={4}>{t('backup:stored.title')}</Title>
          <Text size="sm" c="dimmed">
            {t('backup:stored.retention', { keep: overview.retentionCount, days: overview.retentionDays })}
          </Text>
          <Text size="sm" c="orange" fw={500}>
            {t('backup:stored.ephemeral')}
          </Text>
        </div>
        {isLoading && <Skeleton height={80} />}
        {isError && (
          <Text size="sm" c="red" role="alert">
            {t('backup:stored.loadError')}
          </Text>
        )}
        {data && data.length === 0 && (
          <Empty
            title={t('backup:stored.emptyTitle')}
            description={t('backup:stored.emptyDescription')}
            icon={<IconArchive size={28} stroke={1.5} />}
          />
        )}
        {data && data.length > 0 && (
          <Table.ScrollContainer minWidth={760}>
            <Table verticalSpacing="sm">
              <Table.Thead>
                <Table.Tr>
                  <Table.Th>{t('backup:stored.columns.name')}</Table.Th>
                  <Table.Th>{t('backup:stored.columns.created')}</Table.Th>
                  <Table.Th>{t('backup:stored.columns.size')}</Table.Th>
                  <Table.Th>{t('backup:stored.columns.contents')}</Table.Th>
                  <Table.Th>{t('backup:stored.columns.actions')}</Table.Th>
                </Table.Tr>
              </Table.Thead>
              <Table.Tbody>
                {data.map((file) => (
                  <Table.Tr key={file.id}>
                    <Table.Td>
                      <Group gap={6}>
                        <Text size="sm" fw={600} ff="monospace">
                          {file.fileName}
                        </Text>
                        <Badge size="sm" variant="light" color={file.encrypted ? 'teal' : 'orange'}>
                          {file.encrypted ? t('backup:stored.encrypted') : t('backup:stored.notEncrypted')}
                        </Badge>
                      </Group>
                      {file.createdBy && (
                        <Text size="xs" c="dimmed">
                          {t('backup:stored.createdBy', { user: file.createdBy })}
                        </Text>
                      )}
                    </Table.Td>
                    <Table.Td style={{ whiteSpace: 'nowrap' }}>
                      <RelativeTime value={file.createdAt} size="sm" />
                    </Table.Td>
                    <Table.Td style={{ whiteSpace: 'nowrap' }}>
                      <Text size="sm">{formatBytes(file.sizeBytes)}</Text>
                    </Table.Td>
                    <Table.Td>
                      <BackupContents file={file} />
                    </Table.Td>
                    <Table.Td>
                      <Group gap="xs" wrap="nowrap">
                        <Button
                          size="xs"
                          variant="light"
                          leftSection={<IconDownload size={14} />}
                          onClick={() => download.request(file.id)}
                          loading={download.isPending && download.variables === file.id}
                          aria-label={t('backup:stored.downloadAria', { name: file.fileName })}
                        >
                          {t('backup:stored.download')}
                        </Button>
                        {canImport && (
                          <Button
                            size="xs"
                            variant="light"
                            color="orange"
                            leftSection={<IconRestore size={14} />}
                            onClick={() => onRestore(file)}
                            aria-label={t('backup:stored.restoreAria', { name: file.fileName })}
                          >
                            {t('backup:stored.restore')}
                          </Button>
                        )}
                        <Button
                          size="xs"
                          variant="subtle"
                          color="red"
                          leftSection={<IconTrash size={14} />}
                          onClick={() => confirmDelete(file)}
                          aria-label={t('backup:stored.deleteAria', { name: file.fileName })}
                        >
                          {t('common:actions.delete')}
                        </Button>
                      </Group>
                    </Table.Td>
                  </Table.Tr>
                ))}
              </Table.Tbody>
            </Table>
          </Table.ScrollContainer>
        )}
      </Stack>
    </Card>
  );
}
