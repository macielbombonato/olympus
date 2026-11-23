import { Alert, Badge, Card, Group, Stack, Table, Text, Title } from '@mantine/core';
import { IconAlertTriangle } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import type { BackupOverview } from '../../api/backup';
import { HealthBadge } from '../../components/StatusBadge';
import type { HealthStatus } from '../../api/types';

const HEALTH_VALUES: readonly HealthStatus[] = ['UP', 'DOWN', 'UNKNOWN'];

function toHealth(value: string): HealthStatus {
  return HEALTH_VALUES.find((h) => h === value) ?? 'UNKNOWN';
}

export function BackupModules({ overview }: { overview: BackupOverview }) {
  const { t } = useTranslation('backup');
  return (
    <Card padding="lg">
      <Stack gap="sm">
        <div>
          <Title order={4}>{t('modules.title')}</Title>
          <Text size="sm" c="dimmed">
            {t('modules.description')}
          </Text>
          {overview.modules.length > 0 && (
            <Text size="sm" fw={600} mt={4}>
              {t('modules.summary', {
                included: overview.modules.filter((m) => m.backupSupported).length,
                total: overview.modules.length,
              })}
            </Text>
          )}
        </div>
        {overview.modulesError && (
          <Alert color="red" icon={<IconAlertTriangle size={18} />} title={t('modules.errorTitle')}>
            {t('modules.error', { error: overview.modulesError })}
          </Alert>
        )}
        {overview.modules.length === 0 && !overview.modulesError && (
          <Text size="sm" c="dimmed">
            {t('modules.empty')}
          </Text>
        )}
        {overview.modules.length > 0 && (
          <Table.ScrollContainer minWidth={520}>
            <Table verticalSpacing="sm">
              <Table.Thead>
                <Table.Tr>
                  <Table.Th>{t('modules.columns.module')}</Table.Th>
                  <Table.Th>{t('modules.columns.health')}</Table.Th>
                  <Table.Th>{t('modules.columns.backup')}</Table.Th>
                </Table.Tr>
              </Table.Thead>
              <Table.Tbody>
                {overview.modules.map((m) => (
                  <Table.Tr key={m.key}>
                    <Table.Td>
                      <Group gap={6}>
                        <Text fw={600} size="sm">
                          {m.name}
                        </Text>
                        {!m.enabled && (
                          <Badge size="xs" color="gray" variant="outline">
                            {t('modules.disabled')}
                          </Badge>
                        )}
                      </Group>
                      <Text size="xs" c="dimmed" ff="monospace">
                        {m.key}
                      </Text>
                    </Table.Td>
                    <Table.Td>
                      <HealthBadge status={toHealth(m.healthStatus)} />
                    </Table.Td>
                    <Table.Td>
                      {m.backupSupported ? (
                        <Badge color="teal" variant="light">
                          {t('modules.included')}
                        </Badge>
                      ) : (
                        <Alert color="orange" variant="light" p="xs" icon={<IconAlertTriangle size={16} />} title={t('modules.notIncludedTitle')}>
                          <Text size="xs">{t('modules.notIncludedText')}</Text>
                          {m.reason && (
                            <Text size="xs" c="dimmed" mt={2}>
                              {t('modules.reason', { reason: m.reason })}
                            </Text>
                          )}
                        </Alert>
                      )}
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
