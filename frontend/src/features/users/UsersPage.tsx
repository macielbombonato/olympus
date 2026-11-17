import { ActionIcon, Badge, Button, Group, Menu, Switch, Text, Tooltip, VisuallyHidden } from '@mantine/core';
import { keepPreviousData, useMutation, useQuery } from '@tanstack/react-query';
import { IconDots, IconEye, IconLock, IconLockOpen, IconPencil, IconPlus, IconTrash, IconUsers } from '@tabler/icons-react';
import { Link, useNavigate } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { usersApi } from '../../api/auth';
import { qk, queryClient } from '../../api/queryClient';
import type { User } from '../../api/types';
import { P } from '../../auth/permissions';
import { useAuth } from '../../auth/useAuth';
import { confirmAction } from '../../components/confirm';
import { DataTable, type Column } from '../../components/DataTable';
import { Empty } from '../../components/Empty';
import { PageHeader } from '../../components/PageHeader';
import { RelativeTime } from '../../components/RelativeTime';
import { SearchInput } from '../../components/SearchInput';
import { StatusBadge } from '../../components/StatusBadge';
import { UserAvatar } from '../../components/UserAvatar';
import { notifyError, notifySuccess } from '../../lib/notify';
import { usePagedQueryState } from '../../lib/usePagedQueryState';

export function useUserActions() {
  const { t } = useTranslation(['users', 'common']);
  const invalidate = () => queryClient.invalidateQueries({ queryKey: ['users'] });

  const lock = useMutation({
    mutationFn: (u: User) => (u.status === 'LOCKED' ? usersApi.unlock(u.id) : usersApi.lock(u.id)),
    onSuccess: (u) => {
      notifySuccess(u.status === 'LOCKED' ? t('users:toast.locked', { name: u.name }) : t('users:toast.unlocked', { name: u.name }));
      void invalidate();
    },
    onError: (e) => notifyError(e),
  });
  const remove = useMutation({
    mutationFn: (u: User) => usersApi.remove(u.id),
    onSuccess: (_, u) => {
      notifySuccess(t('users:toast.deleted', { name: u.name }));
      void invalidate();
    },
    onError: (e) => notifyError(e),
  });

  return {
    toggleLock: (u: User) =>
      confirmAction({
        title: u.status === 'LOCKED' ? t('users:confirm.unlockTitle') : t('users:confirm.lockTitle'),
        message: u.status === 'LOCKED' ? t('users:confirm.unlockMessage', { name: u.name }) : t('users:confirm.lockMessage', { name: u.name }),
        confirmLabel: u.status === 'LOCKED' ? t('common:actions.unlock') : t('common:actions.lock'),
        danger: u.status !== 'LOCKED',
        onConfirm: () => lock.mutateAsync(u),
      }),
    remove: (u: User, after?: () => void) =>
      confirmAction({
        title: t('users:confirm.deleteTitle'),
        message: t('users:confirm.deleteMessage', { name: u.name }),
        confirmLabel: t('common:actions.delete'),
        danger: true,
        onConfirm: () => remove.mutateAsync(u).then(() => after?.()),
      }),
  };
}

export function UsersPage() {
  const { t } = useTranslation(['users', 'common']);
  const navigate = useNavigate();
  const { hasPermission } = useAuth();
  const { page, size, q, extras, setPage, setSize, setQ, setExtra } = usePagedQueryState(20, ['all']);
  const allTenants = extras.all === '1';
  const params = { page, size, q: q || undefined, allTenants: allTenants || undefined };
  const { data, isLoading, isFetching } = useQuery({
    queryKey: qk.users(params),
    queryFn: () => usersApi.list(params),
    placeholderData: keepPreviousData,
  });
  const actions = useUserActions();
  const canCreate = hasPermission(P.USER_CREATE);
  const canEdit = hasPermission(P.USER_EDIT);
  const canLock = hasPermission(P.USER_LOCK);
  const canRemove = hasPermission(P.USER_REMOVE);
  const canView = hasPermission(P.USER_VIEW);

  const columns: Column<User>[] = [
    {
      key: 'name',
      header: t('users:fields.name'),
      sortValue: (u) => u.name,
      render: (u) => (
        <Group gap="sm" wrap="nowrap">
          <UserAvatar name={u.name} fileId={u.avatarFileId} radius="xl" />
          <div style={{ minWidth: 0 }}>
            <Group gap={6} wrap="nowrap">
              <Text size="sm" fw={600} truncate>
                {u.name}
              </Text>
              {u.root && (
                <Badge size="xs" color="grape" variant="light">
                  root
                </Badge>
              )}
            </Group>
            <Text size="xs" c="dimmed">
              @{u.username}
              {allTenants ? ` · ${u.tenantKey}` : ''}
            </Text>
          </div>
        </Group>
      ),
    },
    { key: 'email', header: t('users:fields.email'), sortValue: (u) => u.email, render: (u) => <Text size="sm">{u.email}</Text>, visibleFrom: 'md' },
    {
      key: 'groups',
      header: t('users:fields.groups'),
      visibleFrom: 'lg',
      render: (u) =>
        u.groups.length ? (
          <Group gap={4}>
            {u.groups.slice(0, 3).map((g) => (
              <Badge key={g.id} variant="outline" size="sm" style={{ textTransform: 'none' }}>
                {g.name}
              </Badge>
            ))}
            {u.groups.length > 3 && (
              <Tooltip label={u.groups.slice(3).map((g) => g.name).join(', ')}>
                <Badge variant="light" size="sm" color="gray">
                  +{u.groups.length - 3}
                </Badge>
              </Tooltip>
            )}
          </Group>
        ) : (
          <Text size="xs" c="dimmed">
            —
          </Text>
        ),
    },
    { key: 'status', header: t('users:fields.status'), sortValue: (u) => u.status, render: (u) => <StatusBadge status={u.status} /> },
    {
      key: 'lastSignIn',
      header: t('users:fields.lastSignIn'),
      visibleFrom: 'sm',
      sortValue: (u) => u.currentSignInAt ?? u.lastSignInAt ?? '',
      render: (u) => <RelativeTime value={u.currentSignInAt ?? u.lastSignInAt} size="sm" />,
    },
    {
      key: 'actions',
      header: <VisuallyHidden>{t('common:actions.label')}</VisuallyHidden>,
      align: 'right',
      width: 60,
      render: (u) => (
        <Menu position="bottom-end" withinPortal shadow="md">
          <Menu.Target>
            <ActionIcon variant="subtle" color="gray" aria-label={t('common:actions.more', { name: u.name })} onClick={(e) => e.stopPropagation()}>
              <IconDots size={18} />
            </ActionIcon>
          </Menu.Target>
          <Menu.Dropdown onClick={(e) => e.stopPropagation()}>
            {canView && (
              <Menu.Item leftSection={<IconEye size={16} />} component={Link} to={`/users/${u.id}`}>
                {t('common:actions.view')}
              </Menu.Item>
            )}
            {canEdit && (
              <Menu.Item leftSection={<IconPencil size={16} />} component={Link} to={`/users/${u.id}/edit`}>
                {t('common:actions.edit')}
              </Menu.Item>
            )}
            {canLock && (
              <Menu.Item
                leftSection={u.status === 'LOCKED' ? <IconLockOpen size={16} /> : <IconLock size={16} />}
                disabled={u.systemUser}
                onClick={() => actions.toggleLock(u)}
              >
                {u.status === 'LOCKED' ? t('common:actions.unlock') : t('common:actions.lock')}
              </Menu.Item>
            )}
            {u.systemUser && (canLock || canRemove) && <Menu.Label>{t('users:systemUserHint')}</Menu.Label>}
            {canRemove && (
              <>
                <Menu.Divider />
                <Menu.Item
                  color="red"
                  leftSection={<IconTrash size={16} />}
                  disabled={u.systemUser}
                  onClick={() => actions.remove(u)}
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
        title={t('users:list.title')}
        description={t('users:list.description')}
        breadcrumbs={[{ label: t('common:nav.administration') }, { label: t('users:list.title') }]}
        actions={
          canCreate && (
            <Button component={Link} to="/users/new" leftSection={<IconPlus size={16} />}>
              {t('users:list.new')}
            </Button>
          )
        }
      />
      <Group mb="md" justify="space-between" wrap="wrap">
        <SearchInput value={q} onChange={setQ} placeholder={t('users:list.search')} w={{ base: '100%', sm: 360 }} />
        {hasPermission(P.USER_VIEW_ALL_DATA) && (
          <Switch
            label={t('users:list.allTenants')}
            checked={allTenants}
            onChange={(e) => setExtra('all', e.currentTarget.checked ? '1' : null)}
          />
        )}
      </Group>
      <DataTable
        columns={columns}
        rows={data?.content}
        rowKey={(u) => u.id}
        loading={isLoading || isFetching}
        onRowClick={canView ? (u) => navigate(`/users/${u.id}`) : undefined}
        empty={
          <Empty
            icon={<IconUsers size={28} />}
            title={q ? t('common:table.noResults') : t('users:list.empty')}
            description={q ? t('common:table.noResultsHint', { q }) : t('users:list.emptyHint')}
            action={
              q ? (
                <Button variant="light" onClick={() => setQ('')}>
                  {t('common:actions.clearSearch')}
                </Button>
              ) : (
                canCreate && (
                  <Button component={Link} to="/users/new" leftSection={<IconPlus size={16} />}>
                    {t('users:list.new')}
                  </Button>
                )
              )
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
    </>
  );
}
