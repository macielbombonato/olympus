import { Fragment, useState } from 'react';
import { ActionIcon, Alert, Badge, Collapse, Group, List, Stack, Table, Text, Title } from '@mantine/core';
import { IconAlertTriangle, IconChevronDown, IconChevronRight, IconInfoCircle } from '@tabler/icons-react';
import type { TFunction } from 'i18next';
import { useTranslation } from 'react-i18next';
import type { BackupComponent, BackupReport } from '../../api/backup';
import { formatDateTime } from '../../components/RelativeTime';
import { componentLabel, componentStatusColor, formatBytes } from './backupUtils';

function schemaText(c: BackupComponent, t: TFunction): string {
  if (!c.schemaVersion && !c.targetSchemaVersion) return '—';
  if (c.schemaVersion && c.targetSchemaVersion) {
    return t('backup:report.schemaFromTo', { from: c.schemaVersion, to: c.targetSchemaVersion });
  }
  return c.schemaVersion ?? c.targetSchemaVersion ?? '—';
}

function contentsText(c: BackupComponent, t: TFunction): string[] {
  const parts: string[] = [];
  if (c.rows != null) parts.push(t('backup:report.rows', { value: c.rows }));
  if (c.files != null) parts.push(t('backup:report.files', { value: c.files }));
  if (c.bytes != null) parts.push(formatBytes(c.bytes));
  return parts;
}

function ComponentRow({ component }: { component: BackupComponent }) {
  const { t } = useTranslation(['backup', 'common']);
  const [open, setOpen] = useState(false);
  const label = componentLabel(component.name, t);
  const tables = component.tables ?? [];
  const contents = contentsText(component, t);
  return (
    <Fragment>
      <Table.Tr>
        <Table.Td w={40}>
          {tables.length > 0 && (
            <ActionIcon
              variant="subtle"
              color="gray"
              size="sm"
              onClick={() => setOpen((o) => !o)}
              aria-expanded={open}
              aria-label={open ? t('backup:report.hideTables', { name: label }) : t('backup:report.showTables', { name: label })}
            >
              {open ? <IconChevronDown size={16} /> : <IconChevronRight size={16} />}
            </ActionIcon>
          )}
        </Table.Td>
        <Table.Td>
          <Text size="sm" fw={600}>
            {label}
          </Text>
          {component.detail && (
            <Text size="xs" c="dimmed">
              {component.detail}
            </Text>
          )}
        </Table.Td>
        <Table.Td>
          <Badge variant="light" color={componentStatusColor(component.status)}>
            {t(`backup:componentStatus.${component.status}`)}
          </Badge>
        </Table.Td>
        <Table.Td>
          <Text size="sm">{schemaText(component, t)}</Text>
        </Table.Td>
        <Table.Td>
          <Text size="sm">{contents.length ? contents.join(' · ') : '—'}</Text>
        </Table.Td>
      </Table.Tr>
      {tables.length > 0 && (
        <Table.Tr>
          <Table.Td colSpan={5} p={0} style={{ borderBottom: open ? undefined : 'none' }}>
            <Collapse expanded={open}>
              <Table withRowBorders={false} verticalSpacing={4} ml="xl" aria-label={t('backup:report.tablesOf', { name: label })}>
                <Table.Tbody>
                  {tables.map((tb) => (
                    <Table.Tr key={tb.name}>
                      <Table.Td>
                        <Text size="xs" ff="monospace">
                          {tb.name}
                        </Text>
                      </Table.Td>
                      <Table.Td>
                        <Text size="xs">{t('backup:report.rows', { value: tb.rows })}</Text>
                      </Table.Td>
                      <Table.Td>
                        {tb.skippedColumns && tb.skippedColumns.length > 0 && (
                          <Text size="xs" c="orange">
                            {t('backup:report.skippedColumns', { columns: tb.skippedColumns.join(', ') })}
                          </Text>
                        )}
                      </Table.Td>
                    </Table.Tr>
                  ))}
                </Table.Tbody>
              </Table>
            </Collapse>
          </Table.Td>
        </Table.Tr>
      )}
    </Fragment>
  );
}

export function BackupReportView({ report }: { report: BackupReport }) {
  const { t } = useTranslation('backup');
  return (
    <Stack gap="sm" aria-label={t('report.title')} role="region">
      <Title order={5}>{t('report.title')}</Title>
      <Group gap="md">
        <Text size="sm">{t('report.format', { version: report.formatVersion })}</Text>
        {report.platformVersion && <Text size="sm">{t('report.platformVersion', { version: report.platformVersion })}</Text>}
        {report.backupCreatedAt && (
          <Text size="sm">{t('report.createdAt', { date: formatDateTime(report.backupCreatedAt) })}</Text>
        )}
        <Badge variant="light" color={report.encrypted ? 'teal' : 'orange'}>
          {report.encrypted ? t('stored.encrypted') : t('stored.notEncrypted')}
        </Badge>
      </Group>

      {report.sessionInvalidated && (
        <Alert color="blue" icon={<IconInfoCircle size={18} />}>
          {t('report.sessionInvalidated')}
        </Alert>
      )}

      {report.warnings.length > 0 && (
        <Alert color="yellow" icon={<IconAlertTriangle size={18} />} title={t('report.warnings')}>
          <List size="sm">
            {report.warnings.map((w) => (
              <List.Item key={w}>{w}</List.Item>
            ))}
          </List>
        </Alert>
      )}

      {report.modulesWithoutBackup.length > 0 && (
        <Alert color="orange" icon={<IconAlertTriangle size={18} />} title={t('report.modulesWithoutBackup')}>
          <Text size="sm" mb={4}>
            {t('report.modulesWithoutBackupHint')}
          </Text>
          <List size="sm">
            {report.modulesWithoutBackup.map((m) => (
              <List.Item key={m.key}>{t('report.moduleSkip', { name: m.name ?? m.key, key: m.key, reason: m.reason })}</List.Item>
            ))}
          </List>
        </Alert>
      )}

      <Table.ScrollContainer minWidth={620}>
        <Table verticalSpacing="xs">
          <Table.Thead>
            <Table.Tr>
              <Table.Th />
              <Table.Th>{t('report.columns.component')}</Table.Th>
              <Table.Th>{t('report.columns.status')}</Table.Th>
              <Table.Th>{t('report.columns.schema')}</Table.Th>
              <Table.Th>{t('report.columns.contents')}</Table.Th>
            </Table.Tr>
          </Table.Thead>
          <Table.Tbody>
            {report.components.map((c) => (
              <ComponentRow key={c.name} component={c} />
            ))}
          </Table.Tbody>
        </Table>
      </Table.ScrollContainer>
    </Stack>
  );
}
