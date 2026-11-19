import { Fragment, useState } from 'react';
import {
  ActionIcon,
  Badge,
  Code,
  Collapse,
  Group,
  Pagination,
  Paper,
  ScrollArea,
  Select,
  Skeleton,
  Table,
  Text,
} from '@mantine/core';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { IconChevronDown, IconChevronRight, IconFilter, IconHistory } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { coreApi } from '../../api/core';
import { qk } from '../../api/queryClient';
import type { AuditEvent } from '../../api/types';
import { Empty } from '../../components/Empty';
import { PageHeader } from '../../components/PageHeader';
import { RelativeTime } from '../../components/RelativeTime';
import { SearchInput } from '../../components/SearchInput';
import { usePagedQueryState } from '../../lib/usePagedQueryState';
import { ActionBadge } from './auditUi';

const COMMON_ACTIONS = ['CREATE', 'UPDATE', 'DELETE', 'LOGIN', 'LOGOUT', 'LOCK', 'UNLOCK', 'SWITCH_TENANT', 'MOVE_TENANT', 'PASSWORD_RESET'];
const COMMON_ENTITIES = ['User', 'Group', 'Tenant', 'Module', 'CustomField', 'File', 'Session'];

function prettyDetails(details: string | null): string {
  if (!details) return '';
  try {
    return JSON.stringify(JSON.parse(details), null, 2);
  } catch {
    return details;
  }
}

function AuditRow({ ev }: { ev: AuditEvent }) {
  const { t } = useTranslation(['audit', 'common']);
  const [open, setOpen] = useState(false);
  const details = prettyDetails(ev.details);
  return (
    <Fragment>
      <Table.Tr>
        <Table.Td w={40}>
          {details && (
            <ActionIcon
              variant="subtle"
              color="gray"
              size="sm"
              onClick={() => setOpen((o) => !o)}
              aria-expanded={open}
              aria-label={open ? t('audit:hideDetails') : t('audit:showDetails')}
            >
              {open ? <IconChevronDown size={16} /> : <IconChevronRight size={16} />}
            </ActionIcon>
          )}
        </Table.Td>
        <Table.Td style={{ whiteSpace: 'nowrap' }}>
          <RelativeTime value={ev.occurredAt} size="sm" />
        </Table.Td>
        <Table.Td>
          <ActionBadge action={ev.action} />
        </Table.Td>
        <Table.Td>
          <Text size="sm" fw={500}>
            {ev.entity}
          </Text>
          {ev.entityId && (
            <Text size="xs" c="dimmed" ff="monospace" truncate maw={200}>
              {ev.entityId}
            </Text>
          )}
        </Table.Td>
        <Table.Td>
          <Text size="sm">{ev.actorUsername ?? <Text span c="dimmed">{t('audit:system')}</Text>}</Text>
        </Table.Td>
        <Table.Td visibleFrom="md">
          <Badge variant="outline" color="gray" size="sm" style={{ textTransform: 'none' }}>
            {ev.service}
          </Badge>
        </Table.Td>
        <Table.Td visibleFrom="lg">
          <Text size="sm" c="dimmed">
            {ev.tenantKey ?? '—'}
          </Text>
        </Table.Td>
      </Table.Tr>
      {details && (
        <Table.Tr style={{ borderTop: open ? undefined : 0 }}>
          <Table.Td colSpan={7} p={0}>
            <Collapse expanded={open}>
              <Code block m="sm" style={{ whiteSpace: 'pre-wrap', wordBreak: 'break-word' }}>
                {details}
              </Code>
            </Collapse>
          </Table.Td>
        </Table.Tr>
      )}
    </Fragment>
  );
}

export function AuditPage() {
  const { t } = useTranslation(['audit', 'common']);
  const { page, size, q, extras, setPage, setSize, setQ, setExtra } = usePagedQueryState(25, ['entity', 'action']);
  const params = { page, size, q: q || undefined, entity: extras.entity || undefined, action: extras.action || undefined };
  const { data, isLoading } = useQuery({
    queryKey: qk.audit(params),
    queryFn: () => coreApi.audit(params),
    placeholderData: keepPreviousData,
  });

  return (
    <>
      <PageHeader
        title={t('audit:title')}
        description={t('audit:description')}
        breadcrumbs={[{ label: t('common:nav.administration') }, { label: t('audit:title') }]}
      />
      <Group mb="md" gap="sm" wrap="wrap" align="flex-end">
        <SearchInput value={q} onChange={setQ} placeholder={t('audit:search')} w={{ base: '100%', sm: 300 }} />
        <Select
          aria-label={t('audit:filters.entity')}
          placeholder={t('audit:filters.entity')}
          leftSection={<IconFilter size={14} />}
          data={COMMON_ENTITIES}
          searchable
          clearable
          value={extras.entity || null}
          onChange={(v) => setExtra('entity', v)}
          w={{ base: '100%', xs: 200 }}
        />
        <Select
          aria-label={t('audit:filters.action')}
          placeholder={t('audit:filters.action')}
          leftSection={<IconFilter size={14} />}
          data={COMMON_ACTIONS}
          searchable
          clearable
          value={extras.action || null}
          onChange={(v) => setExtra('action', v)}
          w={{ base: '100%', xs: 200 }}
        />
      </Group>

      <Paper withBorder radius="lg">
        <ScrollArea type="auto">
          <Table verticalSpacing="sm" highlightOnHover miw={760}>
            <Table.Thead>
              <Table.Tr>
                <Table.Th w={40} />
                <Table.Th>{t('audit:columns.when')}</Table.Th>
                <Table.Th>{t('audit:columns.action')}</Table.Th>
                <Table.Th>{t('audit:columns.entity')}</Table.Th>
                <Table.Th>{t('audit:columns.actor')}</Table.Th>
                <Table.Th visibleFrom="md">{t('audit:columns.service')}</Table.Th>
                <Table.Th visibleFrom="lg">{t('audit:columns.tenant')}</Table.Th>
              </Table.Tr>
            </Table.Thead>
            <Table.Tbody>
              {isLoading &&
                Array.from({ length: 8 }).map((_, i) => (
                  <Table.Tr key={i}>
                    <Table.Td colSpan={7}>
                      <Skeleton height={18} />
                    </Table.Td>
                  </Table.Tr>
                ))}
              {data?.content.map((ev) => <AuditRow key={ev.id} ev={ev} />)}
            </Table.Tbody>
          </Table>
          {!isLoading && data?.content.length === 0 && (
            <Empty
              icon={<IconHistory size={28} />}
              title={t('audit:empty')}
              description={q || extras.entity || extras.action ? t('audit:emptyFiltered') : undefined}
            />
          )}
        </ScrollArea>
        {data && data.totalElements > 0 && (
          <Group justify="space-between" p="sm">
            <Text size="sm" c="dimmed">
              {t('common:table.showing', {
                from: data.page * data.size + 1,
                to: Math.min((data.page + 1) * data.size, data.totalElements),
                total: data.totalElements,
              })}
            </Text>
            <Group gap="sm">
              <Select
                aria-label={t('common:table.pageSize')}
                w={90}
                size="xs"
                data={['25', '50', '100']}
                value={String(size)}
                onChange={(v) => v && setSize(Number(v))}
                allowDeselect={false}
              />
              <Pagination size="sm" total={Math.max(1, data.totalPages)} value={data.page + 1} onChange={(p) => setPage(p - 1)} />
            </Group>
          </Group>
        )}
      </Paper>
    </>
  );
}

