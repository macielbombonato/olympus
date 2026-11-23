import { Badge, Button, Card, Skeleton, Stack, Table, Text, Title } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import { RelativeTime } from '../../components/RelativeTime';
import { useBackupJobs } from './backupQueries';
import { jobStatusColor } from './backupUtils';

export function RecentJobs({ selectedId, onSelect }: { selectedId: string | null; onSelect: (id: string) => void }) {
  const { t } = useTranslation('backup');
  const { data, isLoading, isError } = useBackupJobs();
  return (
    <Card padding="lg">
      <Stack gap="sm">
        <Title order={4}>{t('jobs.title')}</Title>
        {isLoading && <Skeleton height={60} />}
        {isError && (
          <Text size="sm" c="red" role="alert">
            {t('jobs.loadError')}
          </Text>
        )}
        {data && data.length === 0 && (
          <Text size="sm" c="dimmed">
            {t('jobs.empty')}
          </Text>
        )}
        {data && data.length > 0 && (
          <Table.ScrollContainer minWidth={520}>
            <Table verticalSpacing="xs" highlightOnHover>
              <Table.Thead>
                <Table.Tr>
                  <Table.Th>{t('jobs.columns.type')}</Table.Th>
                  <Table.Th>{t('jobs.columns.status')}</Table.Th>
                  <Table.Th>{t('jobs.columns.user')}</Table.Th>
                  <Table.Th>{t('jobs.columns.when')}</Table.Th>
                  <Table.Th />
                </Table.Tr>
              </Table.Thead>
              <Table.Tbody>
                {data.map((job) => (
                  <Table.Tr key={job.id} bg={job.id === selectedId ? 'var(--mantine-color-blue-light)' : undefined}>
                    <Table.Td>{t(`jobType.${job.type}`)}</Table.Td>
                    <Table.Td>
                      <Badge variant="light" color={jobStatusColor(job.status)}>
                        {t(`jobStatus.${job.status}`)}
                      </Badge>
                    </Table.Td>
                    <Table.Td>{job.requestedBy ?? '—'}</Table.Td>
                    <Table.Td style={{ whiteSpace: 'nowrap' }}>
                      <RelativeTime value={job.createdAt} size="sm" />
                    </Table.Td>
                    <Table.Td>
                      <Button
                        size="xs"
                        variant="subtle"
                        aria-pressed={job.id === selectedId}
                        aria-label={t('jobs.viewAria', { type: t(`jobType.${job.type}`), status: t(`jobStatus.${job.status}`) })}
                        onClick={() => onSelect(job.id)}
                      >
                        {t('jobs.view')}
                      </Button>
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
