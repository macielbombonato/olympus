import { useMemo, useState } from 'react';
import { Accordion, ActionIcon, Badge, Button, Group, Menu, Stack, Text, Tooltip, VisuallyHidden } from '@mantine/core';
import { useMutation, useQuery } from '@tanstack/react-query';
import { IconDots, IconKey, IconLock, IconPencil, IconPlus, IconTrash, IconWorld } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { qk, queryClient } from '../../api/queryClient';
import { ssoApi } from '../../api/sso';
import type { SsoProvider } from '../../api/types';
import { confirmAction } from '../../components/confirm';
import { DataTable, type Column } from '../../components/DataTable';
import { Empty } from '../../components/Empty';
import { PageHeader } from '../../components/PageHeader';
import { notifyError, notifySuccess } from '../../lib/notify';
import { SsoProviderModal } from './SsoProviderModal';
import { sortProviders } from './ssoForm';

function SsoHelp() {
  const { t } = useTranslation('sso');
  return (
    <Accordion variant="contained" mb="md">
      <Accordion.Item value="help">
        <Accordion.Control>{t('help.title')}</Accordion.Control>
        <Accordion.Panel>
          <Stack gap="xs">
            <Text size="sm">{t('help.intro')}</Text>
            <Text size="sm">{t('help.google')}</Text>
            <Text size="sm">{t('help.okta')}</Text>
            <Text size="sm">{t('help.salesforce')}</Text>
            <Text size="sm">{t('help.redirect')}</Text>
          </Stack>
        </Accordion.Panel>
      </Accordion.Item>
    </Accordion>
  );
}

export function SsoProvidersPage() {
  const { t } = useTranslation(['sso', 'common']);
  const { data, isLoading, isFetching } = useQuery({ queryKey: qk.ssoProviders, queryFn: ssoApi.list });
  const rows = useMemo(() => (data ? sortProviders(data) : undefined), [data]);
  const [modal, setModal] = useState<{ provider: SsoProvider | null } | null>(null);

  const remove = useMutation({
    mutationFn: (p: SsoProvider) => ssoApi.remove(p.id),
    onSuccess: (_, p) => {
      notifySuccess(t('sso:toast.deleted', { name: p.displayName }));
      void queryClient.invalidateQueries({ queryKey: qk.ssoProviders });
      void queryClient.invalidateQueries({ queryKey: ['public-sso'] });
    },
    onError: (e) => notifyError(e),
  });

  const columns: Column<SsoProvider>[] = [
    {
      key: 'name',
      header: t('sso:fields.displayName'),
      sortValue: (p) => p.displayName,
      render: (p) => (
        <div>
          <Group gap={6}>
            <Text size="sm" fw={600}>
              {p.displayName}
            </Text>
            {!p.editable && (
              <Tooltip label={t('sso:list.readOnly')}>
                <IconLock size={14} aria-label={t('sso:list.readOnly')} />
              </Tooltip>
            )}
          </Group>
          <Text size="xs" c="dimmed" ff="monospace">
            {p.key}
          </Text>
        </div>
      ),
    },
    {
      key: 'scope',
      header: t('sso:list.scope'),
      sortValue: (p) => (p.global ? '' : (p.tenantName ?? '')),
      render: (p) =>
        p.global ? (
          <Tooltip label={t('sso:list.globalHint')}>
            <Badge variant="light" leftSection={<IconWorld size={12} />}>
              {t('sso:list.global')}
            </Badge>
          </Tooltip>
        ) : (
          <Text size="sm">{p.tenantName ?? p.tenantKey ?? '—'}</Text>
        ),
    },
    {
      key: 'issuer',
      header: t('sso:fields.issuerUri'),
      visibleFrom: 'md',
      render: (p) => (
        <Text size="xs" ff="monospace" c="dimmed">
          {p.issuerUri}
        </Text>
      ),
    },
    {
      key: 'status',
      header: t('sso:list.status'),
      sortValue: (p) => (p.enabled ? 0 : 1),
      render: (p) => (
        <Badge color={p.enabled ? 'teal' : 'gray'} variant="light">
          {p.enabled ? t('sso:list.enabled') : t('sso:list.disabled')}
        </Badge>
      ),
    },
    {
      key: 'actions',
      header: <VisuallyHidden>{t('common:actions.label')}</VisuallyHidden>,
      align: 'right',
      width: 60,
      render: (p) => (
        <Menu position="bottom-end" withinPortal shadow="md">
          <Menu.Target>
            <ActionIcon
              variant="subtle"
              color="gray"
              aria-label={t('common:actions.more', { name: p.displayName })}
              onClick={(e) => e.stopPropagation()}
            >
              <IconDots size={18} />
            </ActionIcon>
          </Menu.Target>
          <Menu.Dropdown onClick={(e) => e.stopPropagation()}>
            <Menu.Item leftSection={<IconPencil size={16} />} onClick={() => setModal({ provider: p })}>
              {p.editable ? t('common:actions.edit') : t('common:actions.view')}
            </Menu.Item>
            {p.editable && (
              <>
                <Menu.Divider />
                <Menu.Item
                  color="red"
                  leftSection={<IconTrash size={16} />}
                  onClick={() =>
                    confirmAction({
                      title: t('sso:confirm.deleteTitle'),
                      message: t('sso:confirm.deleteMessage', { name: p.displayName }),
                      confirmLabel: t('common:actions.delete'),
                      danger: true,
                      onConfirm: () => remove.mutateAsync(p),
                    })
                  }
                >
                  {t('common:actions.delete')}
                </Menu.Item>
              </>
            )}
          </Menu.Dropdown>
        </Menu>
      ),
    },
  ];

  return (
    <>
      <PageHeader
        title={t('sso:list.title')}
        description={t('sso:list.description')}
        breadcrumbs={[{ label: t('common:nav.administration') }, { label: t('sso:list.title') }]}
        actions={
          <Button leftSection={<IconPlus size={16} />} onClick={() => setModal({ provider: null })}>
            {t('sso:list.new')}
          </Button>
        }
      />
      <SsoHelp />
      <DataTable
        columns={columns}
        rows={rows}
        rowKey={(p) => p.id}
        loading={isLoading || isFetching}
        onRowClick={(p) => setModal({ provider: p })}
        empty={<Empty icon={<IconKey size={28} />} title={t('sso:list.empty')} />}
      />
      <SsoProviderModal opened={modal !== null} provider={modal?.provider ?? null} onClose={() => setModal(null)} />
    </>
  );
}
