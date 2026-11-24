import { useState } from 'react';
import { ActionIcon, Avatar, Badge, Button, Group, Menu, Text, Tooltip, VisuallyHidden } from '@mantine/core';
import { keepPreviousData, useMutation, useQuery } from '@tanstack/react-query';
import {
  IconAd2,
  IconArrowsExchange,
  IconBuildingSkyscraper,
  IconChartBar,
  IconCornerDownRight,
  IconDots,
  IconLock,
  IconLockOpen,
  IconMail,
  IconPencil,
  IconPlus,
  IconTrash,
} from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { tenantsApi } from '../../api/auth';
import { qk, queryClient } from '../../api/queryClient';
import type { Tenant } from '../../api/types';
import { P } from '../../auth/permissions';
import { useAuth } from '../../auth/useAuth';
import { confirmAction } from '../../components/confirm';
import { DataTable, type Column } from '../../components/DataTable';
import { getAppIcon } from '../../branding/icons';
import { getPalette } from '../../branding/palettes';
import { Empty } from '../../components/Empty';
import { PageHeader } from '../../components/PageHeader';
import { SearchInput } from '../../components/SearchInput';
import { StatusBadge } from '../../components/StatusBadge';
import { notifyError, notifySuccess } from '../../lib/notify';
import { usePagedQueryState } from '../../lib/usePagedQueryState';
import { TenantModal } from './TenantModal';
import { useSwitchTenant } from './useSwitchTenant';

export function TenantsPage() {
  const { t } = useTranslation(['tenants', 'common']);
  const { me, hasPermission } = useAuth();
  const { page, size, q, setPage, setSize, setQ } = usePagedQueryState();
  const params = { page, size, q: q || undefined };
  const { data, isLoading, isFetching } = useQuery({
    queryKey: qk.tenants(params),
    queryFn: () => tenantsApi.list(params),
    placeholderData: keepPreviousData,
  });
  const [modal, setModal] = useState<{ tenant: Tenant | null } | null>(null);
  const switchTenant = useSwitchTenant();

  const canCreate = hasPermission(P.TENANT_CREATE);
  const canEdit = hasPermission(P.TENANT_EDIT);
  const canRemove = hasPermission(P.TENANT_REMOVE);
  const canSwitch = hasPermission(P.TENANT_MANAGER);

  const invalidate = () => queryClient.invalidateQueries({ queryKey: ['tenants'] });
  const lock = useMutation({
    mutationFn: (tn: Tenant) => (tn.status === 'LOCKED' ? tenantsApi.unlock(tn.id) : tenantsApi.lock(tn.id)),
    onSuccess: (tn) => {
      notifySuccess(tn.status === 'LOCKED' ? t('tenants:toast.locked', { name: tn.name }) : t('tenants:toast.unlocked', { name: tn.name }));
      void invalidate();
    },
    onError: (e) => notifyError(e),
  });
  const remove = useMutation({
    mutationFn: (tn: Tenant) => tenantsApi.remove(tn.id),
    onSuccess: (_, tn) => {
      notifySuccess(t('tenants:toast.deleted', { name: tn.name }));
      void invalidate();
    },
    onError: (e) => notifyError(e),
  });

  const columns: Column<Tenant>[] = [
    {
      key: 'name',
      header: t('tenants:fields.name'),
      sortValue: (tn) => tn.name,
      render: (tn) => {
        const Mark = getAppIcon(tn.iconId).Icon;
        return (
          <Group gap="sm" wrap="nowrap" style={{ paddingInlineStart: (tn.depth ?? 0) * 24 }}>
            {tn.depth > 0 && <IconCornerDownRight size={16} color="var(--mantine-color-dimmed)" aria-hidden />}
            <Avatar color={getPalette(tn.paletteId).light.primary} radius="md" variant="filled" aria-hidden>
              <Mark size={18} />
            </Avatar>
            <div>
              <Group gap={6}>
                <Text size="sm" fw={600}>
                  {tn.name}
                </Text>
                {tn.id === me?.tenant.id && (
                  <Badge size="xs" variant="light">
                    {t('tenants:list.current')}
                  </Badge>
                )}
              </Group>
              <Text size="xs" c="dimmed" ff="monospace">
                {tn.key}
              </Text>
            </div>
          </Group>
        );
      },
    },
    {
      key: 'master',
      header: t('tenants:list.master'),
      visibleFrom: 'sm',
      render: (tn) => (
        <Text size="sm" c={tn.parentTenantName ? undefined : 'dimmed'}>
          {tn.parentTenantName ?? '—'}
        </Text>
      ),
    },
    { key: 'users', header: t('tenants:fields.users'), sortValue: (tn) => tn.userCount, render: (tn) => <Badge variant="light" color="gray">{tn.userCount}</Badge> },
    {
      key: 'features',
      header: t('tenants:fields.features'),
      visibleFrom: 'md',
      render: (tn) => (
        <Group gap={6}>
          {tn.emailUseTenantConfig && (
            <Tooltip label={t('tenants:list.ownSmtp')}>
              <IconMail size={16} aria-label={t('tenants:list.ownSmtp')} />
            </Tooltip>
          )}
          {tn.analyticsId && (
            <Tooltip label={t('tenants:list.analytics')}>
              <IconChartBar size={16} aria-label={t('tenants:list.analytics')} />
            </Tooltip>
          )}
          {tn.showAds && (
            <Tooltip label={t('tenants:list.ads')}>
              <IconAd2 size={16} aria-label={t('tenants:list.ads')} />
            </Tooltip>
          )}
          {!tn.emailUseTenantConfig && !tn.analyticsId && !tn.showAds && (
            <Text size="xs" c="dimmed">
              —
            </Text>
          )}
        </Group>
      ),
    },
    {
      key: 'status',
      header: t('tenants:fields.status'),
      sortValue: (tn) => tn.effectiveStatus ?? tn.status,
      render: (tn) =>
        tn.status === 'ACTIVE' && tn.effectiveStatus === 'LOCKED' ? (
          <Tooltip label={t('tenants:list.blockedByMasterHint', { name: tn.blockedByTenantName ?? '' })}>
            <Badge color="orange" variant="light" leftSection={<IconLock size={12} />}>
              {t('tenants:list.blockedByMaster')}
            </Badge>
          </Tooltip>
        ) : (
          <StatusBadge status={tn.status} />
        ),
    },
    {
      key: 'actions',
      header: <VisuallyHidden>{t('common:actions.label')}</VisuallyHidden>,
      align: 'right',
      width: 60,
      render: (tn) => {
        const isCurrent = tn.id === me?.tenant.id;
        const deleteBlocker = tn.defaultTenant
          ? t('tenants:list.defaultTenant')
          : tn.childCount > 0
            ? t('tenants:list.hasChildren')
            : null;
        return (
          <Menu position="bottom-end" withinPortal shadow="md">
            <Menu.Target>
              <ActionIcon variant="subtle" color="gray" aria-label={t('common:actions.more', { name: tn.name })} onClick={(e) => e.stopPropagation()}>
                <IconDots size={18} />
              </ActionIcon>
            </Menu.Target>
            <Menu.Dropdown onClick={(e) => e.stopPropagation()}>
              {canEdit && (
                <Menu.Item leftSection={<IconPencil size={16} />} onClick={() => setModal({ tenant: tn })}>
                  {t('common:actions.edit')}
                </Menu.Item>
              )}
              {canSwitch && (
                <Menu.Item
                  leftSection={<IconArrowsExchange size={16} />}
                  disabled={isCurrent || (tn.effectiveStatus ?? tn.status) === 'LOCKED'}
                  onClick={() =>
                    confirmAction({
                      title: t('tenants:switch.confirmTitle'),
                      message: t('tenants:switch.confirmMessage', { name: tn.name }),
                      confirmLabel: t('tenants:switch.action'),
                      onConfirm: () => switchTenant.mutateAsync(tn.id),
                    })
                  }
                >
                  {t('tenants:switch.action')}
                </Menu.Item>
              )}
              {canEdit && (
                <Menu.Item
                  leftSection={tn.status === 'LOCKED' ? <IconLockOpen size={16} /> : <IconLock size={16} />}
                  disabled={isCurrent}
                  onClick={() =>
                    confirmAction({
                      title: tn.status === 'LOCKED' ? t('tenants:confirm.unlockTitle') : t('tenants:confirm.lockTitle'),
                      message:
                        tn.status === 'LOCKED'
                          ? t('tenants:confirm.unlockMessage', { name: tn.name })
                          : [
                              t('tenants:confirm.lockMessage', { name: tn.name }),
                              tn.childCount > 0 ? t('tenants:confirm.lockChildren', { count: tn.childCount }) : '',
                            ]
                              .filter(Boolean)
                              .join(' '),
                      confirmLabel: tn.status === 'LOCKED' ? t('common:actions.unlock') : t('common:actions.lock'),
                      danger: tn.status !== 'LOCKED',
                      onConfirm: () => lock.mutateAsync(tn),
                    })
                  }
                >
                  {tn.status === 'LOCKED' ? t('common:actions.unlock') : t('common:actions.lock')}
                </Menu.Item>
              )}
              {canRemove && (
                <>
                  <Menu.Divider />
                  <Menu.Item
                    color="red"
                    leftSection={<IconTrash size={16} />}
                    disabled={isCurrent || !!deleteBlocker}
                    onClick={() =>
                      confirmAction({
                        title: t('tenants:confirm.deleteTitle'),
                        message: t('tenants:confirm.deleteMessage', { name: tn.name, count: tn.userCount }),
                        confirmLabel: t('common:actions.delete'),
                        danger: true,
                        onConfirm: () => remove.mutateAsync(tn),
                      })
                    }
                  >
                    {t('common:actions.delete')}
                  </Menu.Item>
                </>
              )}
              {canRemove && !isCurrent && deleteBlocker && <Menu.Label>{deleteBlocker}</Menu.Label>}
              {isCurrent && <Menu.Label>{t('tenants:list.currentHint')}</Menu.Label>}
            </Menu.Dropdown>
          </Menu>
        );
      },
    },
  ];

  return (
    <>
      <PageHeader
        title={t('tenants:list.title')}
        description={t('tenants:list.description')}
        breadcrumbs={[{ label: t('common:nav.administration') }, { label: t('tenants:list.title') }]}
        actions={
          canCreate && (
            <Button leftSection={<IconPlus size={16} />} onClick={() => setModal({ tenant: null })}>
              {t('tenants:list.new')}
            </Button>
          )
        }
      />
      <Group mb="md">
        <SearchInput value={q} onChange={setQ} placeholder={t('tenants:list.search')} w={{ base: '100%', sm: 360 }} />
      </Group>
      <DataTable
        columns={columns}
        rows={data?.content}
        rowKey={(tn) => tn.id}
        loading={isLoading || isFetching}
        onRowClick={canEdit ? (tn) => setModal({ tenant: tn }) : undefined}
        empty={
          <Empty
            icon={<IconBuildingSkyscraper size={28} />}
            title={q ? t('common:table.noResults') : t('tenants:list.empty')}
            description={q ? t('common:table.noResultsHint', { q }) : undefined}
          />
        }
        pager={
          data && {
            page: data.page,
            size: data.size,
            totalElements: data.totalElements,
            totalPages: data.totalPages,
            onPageChange: setPage,
            onSizeChange: setSize,
          }
        }
      />
      <TenantModal opened={modal !== null} tenant={modal?.tenant ?? null} onClose={() => setModal(null)} />
    </>
  );
}
