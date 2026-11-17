import { useMemo, useState } from 'react';
import { ActionIcon, Badge, Button, Code, Group, Text, Tooltip, VisuallyHidden } from '@mantine/core';
import { useMutation, useQuery } from '@tanstack/react-query';
import { IconForms, IconPencil, IconPlus, IconTrash } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { coreApi } from '../../api/core';
import { qk, queryClient } from '../../api/queryClient';
import type { CustomField } from '../../api/types';
import { confirmAction } from '../../components/confirm';
import { DataTable, type Column } from '../../components/DataTable';
import { Empty } from '../../components/Empty';
import { PageHeader } from '../../components/PageHeader';
import { SearchInput } from '../../components/SearchInput';
import { notifyError, notifySuccess } from '../../lib/notify';
import { CustomFieldModal, TYPES_WITH_OPTIONS } from './CustomFieldModal';

export function CustomFieldsPage() {
  const { t } = useTranslation(['customFields', 'common']);
  const { data, isLoading } = useQuery({ queryKey: qk.customFields, queryFn: coreApi.customFields });
  const [search, setSearch] = useState('');
  const [modal, setModal] = useState<{ field: CustomField | null } | null>(null);

  const rows = useMemo(() => {
    const needle = search.trim().toLowerCase();
    return [...(data ?? [])]
      .sort((a, b) => a.sortOrder - b.sortOrder || a.label.localeCompare(b.label))
      .filter((f) => !needle || f.name.toLowerCase().includes(needle) || f.label.toLowerCase().includes(needle));
  }, [data, search]);
  const nextSortOrder = (data ?? []).reduce((m, f) => Math.max(m, f.sortOrder), 0) + 10;

  const remove = useMutation({
    mutationFn: (f: CustomField) => coreApi.deleteCustomField(f.id),
    onSuccess: (_, f) => {
      notifySuccess(t('customFields:toast.deleted', { label: f.label }));
      void queryClient.invalidateQueries({ queryKey: qk.customFields });
    },
    onError: (e) => notifyError(e),
  });

  const columns: Column<CustomField>[] = [
    { key: 'order', header: '#', width: 60, sortValue: (f) => f.sortOrder, render: (f) => <Text size="sm" c="dimmed">{f.sortOrder}</Text> },
    {
      key: 'label',
      header: t('customFields:fields.label'),
      sortValue: (f) => f.label,
      render: (f) => (
        <div>
          <Group gap={6}>
            <Text size="sm" fw={600}>
              {f.label}
            </Text>
            {f.required && (
              <Badge size="xs" color="red" variant="light">
                {t('customFields:fields.required')}
              </Badge>
            )}
          </Group>
          <Code fz="xs">{f.name}</Code>
        </div>
      ),
    },
    {
      key: 'type',
      header: t('customFields:fields.type'),
      sortValue: (f) => f.type,
      render: (f) => <Badge variant="light">{t(`customFields:types.${f.type}`)}</Badge>,
    },
    {
      key: 'options',
      header: t('customFields:fields.options'),
      visibleFrom: 'md',
      render: (f) =>
        TYPES_WITH_OPTIONS.includes(f.type) ? (
          <Tooltip label={f.options.join(', ')} disabled={!f.options.length} multiline maw={320}>
            <Text size="sm" lineClamp={1} maw={260}>
              {f.options.join(', ') || '—'}
            </Text>
          </Tooltip>
        ) : (
          <Text size="sm" c="dimmed">
            —
          </Text>
        ),
    },
    {
      key: 'default',
      header: t('customFields:fields.defaultValue'),
      visibleFrom: 'lg',
      render: (f) => <Text size="sm">{f.defaultValue || '—'}</Text>,
    },
    {
      key: 'actions',
      header: <VisuallyHidden>{t('common:actions.label')}</VisuallyHidden>,
      align: 'right',
      width: 100,
      render: (f) => (
        <Group gap={4} justify="flex-end" wrap="nowrap">
          <Tooltip label={t('common:actions.edit')}>
            <ActionIcon variant="subtle" aria-label={`${t('common:actions.edit')} ${f.label}`} onClick={() => setModal({ field: f })}>
              <IconPencil size={18} />
            </ActionIcon>
          </Tooltip>
          <Tooltip label={t('common:actions.delete')}>
            <ActionIcon
              variant="subtle"
              color="red"
              aria-label={`${t('common:actions.delete')} ${f.label}`}
              onClick={(e) => {
                e.stopPropagation();
                confirmAction({
                  title: t('customFields:confirm.deleteTitle'),
                  message: t('customFields:confirm.deleteMessage', { label: f.label }),
                  confirmLabel: t('common:actions.delete'),
                  danger: true,
                  onConfirm: () => remove.mutateAsync(f),
                });
              }}
            >
              <IconTrash size={18} />
            </ActionIcon>
          </Tooltip>
        </Group>
      ),
    },
  ];

  return (
    <>
      <PageHeader
        title={t('customFields:list.title')}
        description={t('customFields:list.description')}
        breadcrumbs={[{ label: t('common:nav.administration') }, { label: t('customFields:list.title') }]}
        actions={
          <Button leftSection={<IconPlus size={16} />} onClick={() => setModal({ field: null })}>
            {t('customFields:list.new')}
          </Button>
        }
      />
      <Group mb="md">
        <SearchInput value={search} onChange={setSearch} placeholder={t('customFields:list.search')} w={{ base: '100%', sm: 360 }} />
      </Group>
      <DataTable
        columns={columns}
        rows={isLoading ? undefined : rows}
        rowKey={(f) => f.id}
        loading={isLoading}
        empty={
          <Empty
            icon={<IconForms size={28} />}
            title={search ? t('common:table.noResults') : t('customFields:list.empty')}
            description={search ? undefined : t('customFields:list.emptyHint')}
            action={
              !search && (
                <Button leftSection={<IconPlus size={16} />} onClick={() => setModal({ field: null })}>
                  {t('customFields:list.new')}
                </Button>
              )
            }
          />
        }
      />
      <CustomFieldModal
        opened={modal !== null}
        field={modal?.field ?? null}
        onClose={() => setModal(null)}
        nextSortOrder={nextSortOrder}
      />
    </>
  );
}
