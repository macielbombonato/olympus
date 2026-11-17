import { useState } from 'react';
import { ActionIcon, Badge, Button, Group, Menu, Text, VisuallyHidden } from '@mantine/core';
import { keepPreviousData, useMutation, useQuery } from '@tanstack/react-query';
import { IconDots, IconLock, IconLockOpen, IconPencil, IconPlus, IconTrash, IconUsersGroup } from '@tabler/icons-react';
import { useSearchParams } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { groupsApi } from '../../api/auth';
import { qk, queryClient } from '../../api/queryClient';
import type { Group as GroupT } from '../../api/types';
import { P } from '../../auth/permissions';
import { useAuth } from '../../auth/useAuth';
import { confirmAction } from '../../components/confirm';
import { DataTable, type Column } from '../../components/DataTable';
import { Empty } from '../../components/Empty';
import { PageHeader } from '../../components/PageHeader';
import { SearchInput } from '../../components/SearchInput';
import { StatusBadge } from '../../components/StatusBadge';
import { notifyError, notifySuccess } from '../../lib/notify';
import { usePagedQueryState } from '../../lib/usePagedQueryState';
import { GroupDrawer } from './GroupDrawer';
import { RootBadge } from './RootBadge';

export function GroupsPage() {
  const { t } = useTranslation(['groups', 'common']);
  const { hasPermission } = useAuth();
  const { page, size, q, setPage, setSize, setQ } = usePagedQueryState();
  const params = { page, size, q: q || undefined };
  const { data, isLoading, isFetching } = useQuery({
    queryKey: qk.groups(params),
    queryFn: () => groupsApi.list(params),
    placeholderData: keepPreviousData,
  });
  const [searchParams, setSearchParams] = useSearchParams();
  const [drawer, setDrawer] = useState<{ id: string | null } | null>(() => {
    const g = searchParams.get('group');
    return g ? { id: g === 'new' ? null : g } : null;
  });
  const openDrawer = (id: string | null) => {
    setDrawer({ id });
  };
  const closeDrawer = () => {
    setDrawer(null);
    if (searchParams.has('group')) {
      searchParams.delete('group');
      setSearchParams(searchParams, { replace: true });
    }
  };

  const canCreate = hasPermission(P.GROUP_CREATE);
  const canEdit = hasPermission(P.GROUP_EDIT);
  const canRemove = hasPermission(P.GROUP_REMOVE);

  const invalidate = () => queryClient.invalidateQueries({ queryKey: ['groups'] });
  const lock = useMutation({
    mutationFn: (g: GroupT) => (g.status === 'LOCKED' ? groupsApi.unlock(g.id) : groupsApi.lock(g.id)),
    onSuccess: (g) => {
      notifySuccess(g.status === 'LOCKED' ? t('groups:toast.locked', { name: g.name }) : t('groups:toast.unlocked', { name: g.name }));
      void invalidate();
    },
    onError: (e) => notifyError(e),
  });
  const remove = useMutation({
    mutationFn: (g: GroupT) => groupsApi.remove(g.id),
    onSuccess: (_, g) => {
      notifySuccess(t('groups:toast.deleted', { name: g.name }));
      void invalidate();
    },
    onError: (e) => notifyError(e),
  });

  const columns: Column<GroupT>[] = [
    {
      key: 'name',
      header: t('groups:fields.name'),
      sortValue: (g) => g.name,
      render: (g) => (
        <div>
          <Group gap={6}>
            <Text size="sm" fw={600}>
              {g.name}
            </Text>
            {g.root && <RootBadge />}
          </Group>
          {g.description && (
            <Text size="xs" c="dimmed" lineClamp={1}>
              {g.description}
            </Text>
          )}
        </div>
      ),
    },
    {
      key: 'members',
      header: t('groups:fields.members'),
      sortValue: (g) => g.memberCount,
      render: (g) => <Badge variant="light" color="gray">{g.memberCount}</Badge>,
    },
    {
      key: 'permissions',
      header: t('groups:fields.permissions'),
      visibleFrom: 'sm',
      sortValue: (g) => (g.root ? Number.MAX_SAFE_INTEGER : g.permissions.length),
      render: (g) =>
        g.root ? (
          <Text size="sm" c="grape">
            {t('groups:root.all')}
          </Text>
        ) : (
          <Text size="sm">{t('groups:list.permissionCount', { count: g.permissions.length })}</Text>
        ),
    },
    { key: 'status', header: t('groups:fields.status'), sortValue: (g) => g.status, render: (g) => <StatusBadge status={g.status} /> },
    {
      key: 'actions',
      header: <VisuallyHidden>{t('common:actions.label')}</VisuallyHidden>,
      align: 'right',
      width: 60,
      render: (g) => {
        const protectedGroup = g.root || g.systemGroup;
        return (
          <Menu position="bottom-end" withinPortal shadow="md">
            <Menu.Target>
              <ActionIcon variant="subtle" color="gray" aria-label={t('common:actions.more', { name: g.name })} onClick={(e) => e.stopPropagation()}>
                <IconDots size={18} />
              </ActionIcon>
            </Menu.Target>
            <Menu.Dropdown onClick={(e) => e.stopPropagation()}>
              <Menu.Item leftSection={<IconPencil size={16} />} onClick={() => openDrawer(g.id)}>
                {canEdit ? t('common:actions.edit') : t('common:actions.view')}
              </Menu.Item>
              {canEdit && (
                <Menu.Item
                  leftSection={g.status === 'LOCKED' ? <IconLockOpen size={16} /> : <IconLock size={16} />}
                  disabled={g.root}
                  onClick={() =>
                    confirmAction({
                      title: g.status === 'LOCKED' ? t('groups:confirm.unlockTitle') : t('groups:confirm.lockTitle'),
                      message:
                        g.status === 'LOCKED'
                          ? t('groups:confirm.unlockMessage', { name: g.name })
                          : t('groups:confirm.lockMessage', { name: g.name }),
                      confirmLabel: g.status === 'LOCKED' ? t('common:actions.unlock') : t('common:actions.lock'),
                      danger: g.status !== 'LOCKED',
                      onConfirm: () => lock.mutateAsync(g),
                    })
                  }
                >
                  {g.status === 'LOCKED' ? t('common:actions.unlock') : t('common:actions.lock')}
                </Menu.Item>
              )}
              {canRemove && (
                <>
                  <Menu.Divider />
                  <Menu.Item
                    color="red"
                    leftSection={<IconTrash size={16} />}
                    disabled={protectedGroup}
                    onClick={() =>
                      confirmAction({
                        title: t('groups:confirm.deleteTitle'),
                        message: t('groups:confirm.deleteMessage', { name: g.name, count: g.memberCount }),
                        confirmLabel: t('common:actions.delete'),
                        danger: true,
                        onConfirm: () => remove.mutateAsync(g),
                      })
                    }
                  >
                    {t('common:actions.delete')}
                  </Menu.Item>
                </>
              )}
              {protectedGroup && <Menu.Label>{t('groups:root.protected')}</Menu.Label>}
            </Menu.Dropdown>
          </Menu>
        );
      },
    },
  ];

  return (
    <>
      <PageHeader
        title={t('groups:list.title')}
        description={t('groups:list.description')}
        breadcrumbs={[{ label: t('common:nav.administration') }, { label: t('groups:list.title') }]}
        actions={
          canCreate && (
            <Button leftSection={<IconPlus size={16} />} onClick={() => openDrawer(null)}>
              {t('groups:list.new')}
            </Button>
          )
        }
      />
      <Group mb="md">
        <SearchInput value={q} onChange={setQ} placeholder={t('groups:list.search')} w={{ base: '100%', sm: 360 }} />
      </Group>
      <DataTable
        columns={columns}
        rows={data?.content}
        rowKey={(g) => g.id}
        loading={isLoading || isFetching}
        onRowClick={(g) => openDrawer(g.id)}
        empty={
          <Empty
            icon={<IconUsersGroup size={28} />}
            title={q ? t('common:table.noResults') : t('groups:list.empty')}
            description={q ? t('common:table.noResultsHint', { q }) : undefined}
            action={
              canCreate && !q ? (
                <Button leftSection={<IconPlus size={16} />} onClick={() => openDrawer(null)}>
                  {t('groups:list.new')}
                </Button>
              ) : undefined
            }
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
      <GroupDrawer
        opened={drawer !== null}
        groupId={drawer?.id ?? null}
        onClose={closeDrawer}
      />
    </>
  );
}
