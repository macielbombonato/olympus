import {
  Alert,
  Badge,
  Button,
  Card,
  Code,
  Grid,
  Group,
  Menu,
  SimpleGrid,
  Skeleton,
  Stack,
  Text,
  Title,
} from '@mantine/core';
import { useDisclosure } from '@mantine/hooks';
import { useQuery } from '@tanstack/react-query';
import {
  IconChevronDown,
  IconCrown,
  IconKey,
  IconLock,
  IconLockOpen,
  IconPencil,
  IconTrash,
} from '@tabler/icons-react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { usersApi } from '../../api/auth';
import { coreApi } from '../../api/core';
import { getStatus } from '../../api/errors';
import { qk } from '../../api/queryClient';
import type { CustomField, CustomFieldValue } from '../../api/types';
import { P } from '../../auth/permissions';
import { useAuth } from '../../auth/useAuth';
import { Detail } from '../../components/Detail';
import { PageHeader } from '../../components/PageHeader';
import { formatDateTime, RelativeTime } from '../../components/RelativeTime';
import { StatusBadge } from '../../components/StatusBadge';
import { UserAvatar } from '../../components/UserAvatar';
import { NotFoundPage } from '../errors/NotFoundPage';
import { SetPasswordModal } from './SetPasswordModal';
import { useUserActions } from './UsersPage';

function customValueLabel(field: CustomField, values: CustomFieldValue[] | undefined, yes: string, no: string) {
  const v = values?.find((x) => x.fieldId === field.id)?.value;
  if (v == null || v === '') return '—';
  if (field.type === 'CHECKBOX') return v === 'true' ? yes : no;
  if (field.type === 'SELECT_MULTIPLE') return v.split(',').join(', ');
  return v;
}

export function UserViewPage() {
  const { id = '' } = useParams();
  const { t } = useTranslation(['users', 'common']);
  const navigate = useNavigate();
  const { hasPermission } = useAuth();
  const [pwOpened, pw] = useDisclosure(false);
  const { data: user, isLoading, error } = useQuery({ queryKey: qk.user(id), queryFn: () => usersApi.get(id) });
  const fields = useQuery({ queryKey: qk.customFields, queryFn: coreApi.customFields });
  const values = useQuery({ queryKey: qk.customFieldValues(id), queryFn: () => coreApi.customFieldValues(id) });
  const actions = useUserActions();

  if (getStatus(error) === 404) return <NotFoundPage />;
  if (isLoading || !user) {
    return (
      <Stack>
        <Skeleton height={60} />
        <Skeleton height={180} />
        <Skeleton height={240} />
      </Stack>
    );
  }

  const canEdit = hasPermission(P.USER_EDIT);
  const canLock = hasPermission(P.USER_LOCK) && !user.systemUser;
  const canRemove = hasPermission(P.USER_REMOVE) && !user.systemUser;

  return (
    <>
      <PageHeader
        title={user.name}
        breadcrumbs={[{ label: t('users:list.title'), to: '/users' }, { label: user.name }]}
        actions={
          <>
            {canEdit && (
              <Button component={Link} to={`/users/${user.id}/edit`} leftSection={<IconPencil size={16} />}>
                {t('common:actions.edit')}
              </Button>
            )}
            {(canEdit || canLock || canRemove) && (
              <Menu position="bottom-end" shadow="md">
                <Menu.Target>
                  <Button variant="default" rightSection={<IconChevronDown size={14} />}>
                    {t('common:actions.moreActions')}
                  </Button>
                </Menu.Target>
                <Menu.Dropdown>
                  {canEdit && (
                    <Menu.Item leftSection={<IconKey size={16} />} onClick={pw.open}>
                      {t('users:setPassword.title')}
                    </Menu.Item>
                  )}
                  {canLock && (
                    <Menu.Item
                      leftSection={user.status === 'LOCKED' ? <IconLockOpen size={16} /> : <IconLock size={16} />}
                      onClick={() => actions.toggleLock(user)}
                    >
                      {user.status === 'LOCKED' ? t('common:actions.unlock') : t('common:actions.lock')}
                    </Menu.Item>
                  )}
                  {canRemove && (
                    <Menu.Item color="red" leftSection={<IconTrash size={16} />} onClick={() => actions.remove(user, () => navigate('/users'))}>
                      {t('common:actions.delete')}
                    </Menu.Item>
                  )}
                </Menu.Dropdown>
              </Menu>
            )}
          </>
        }
      />

      <Grid gap="lg">
        <Grid.Col span={{ base: 12, md: 4 }}>
          <Card padding="lg">
            <Stack align="center" gap={6}>
              <UserAvatar name={user.name} fileId={user.avatarFileId} size={96} radius={96} />
              <Title order={3} ta="center">
                {user.name}
              </Title>
              <Text c="dimmed" size="sm">
                @{user.username}
              </Text>
              <Group gap={6}>
                <StatusBadge status={user.status} />
                {user.root && (
                  <Badge color="grape" variant="light" leftSection={<IconCrown size={12} />}>
                    {t('users:view.root')}
                  </Badge>
                )}
                {user.systemUser && (
                  <Badge color="gray" variant="outline">
                    {t('users:view.system')}
                  </Badge>
                )}
              </Group>
            </Stack>
            <Stack mt="lg" gap="sm">
              <Detail label={t('users:fields.email')}>{user.email}</Detail>
              <Detail label={t('users:fields.mobile')}>{user.mobile || '—'}</Detail>
              <Detail label={t('users:fields.locale')}>{user.locale || '—'}</Detail>
              <Detail label={t('users:fields.tenant')}>{user.tenantName} ({user.tenantKey})</Detail>
              {(user.tenants ?? []).length > 1 && (
                <Detail label={t('users:form.tenantsList')}>
                  <Group gap={4}>
                    {user.tenants.map((ref) => (
                      <Badge key={ref.id} variant={ref.id === user.tenantId ? 'filled' : 'light'} style={{ textTransform: 'none' }}>
                        {ref.name}
                      </Badge>
                    ))}
                  </Group>
                </Detail>
              )}
              <Detail label={t('users:view.createdAt')}>{formatDateTime(user.createdAt)}</Detail>
              <Detail label={t('users:view.updatedAt')}>{formatDateTime(user.updatedAt)}</Detail>
            </Stack>
          </Card>
        </Grid.Col>

        <Grid.Col span={{ base: 12, md: 8 }}>
          <Stack gap="lg">
            <Card padding="lg">
              <Title order={4} mb="md">
                {t('users:view.signIns')}
              </Title>
              <SimpleGrid cols={{ base: 1, sm: 3 }}>
                <Detail label={t('users:view.signInCount')}>
                  <Text fz={28} fw={750}>
                    {user.signInCount}
                  </Text>
                </Detail>
                <Detail label={t('users:view.currentSignIn')}>
                  <RelativeTime value={user.currentSignInAt} size="sm" />
                  {user.currentSignInIp && (
                    <Text size="xs" c="dimmed">
                      IP {user.currentSignInIp}
                    </Text>
                  )}
                </Detail>
                <Detail label={t('users:view.lastSignIn')}>
                  <RelativeTime value={user.lastSignInAt} size="sm" />
                  {user.lastSignInIp && (
                    <Text size="xs" c="dimmed">
                      IP {user.lastSignInIp}
                    </Text>
                  )}
                </Detail>
              </SimpleGrid>
            </Card>

            <Card padding="lg">
              <Title order={4} mb="md">
                {t('users:fields.groups')}
              </Title>
              {user.groups.length ? (
                <Group gap="xs">
                  {user.groups.map((g) => (
                    <Badge key={g.id} variant="light" size="lg" style={{ textTransform: 'none' }}>
                      {g.name}
                    </Badge>
                  ))}
                </Group>
              ) : (
                <Text size="sm" c="dimmed">
                  {t('users:view.noGroups')}
                </Text>
              )}
            </Card>

            <Card padding="lg">
              <Group justify="space-between" mb="xs">
                <Title order={4}>{t('users:view.effectivePermissions')}</Title>
                <Badge variant="light">{user.root ? '∞' : user.effectivePermissions.length}</Badge>
              </Group>
              <Text size="sm" c="dimmed" mb="md">
                {t('common:permissions.effectiveHelp')}
              </Text>
              {user.root ? (
                <Alert color="grape" icon={<IconCrown size={18} />}>
                  {t('users:view.rootAllPermissions')}
                </Alert>
              ) : user.effectivePermissions.length ? (
                <Group gap={6}>
                  {[...user.effectivePermissions].sort().map((p) => (
                    <Code key={p} c={user.permissions.includes(p) ? undefined : 'dimmed'}>
                      {p}
                    </Code>
                  ))}
                </Group>
              ) : (
                <Text size="sm" c="dimmed">
                  {t('users:view.noPermissions')}
                </Text>
              )}
              {!user.root && user.permissions.length > 0 && (
                <Text size="xs" c="dimmed" mt="sm">
                  {t('users:view.directCount', { count: user.permissions.length })}
                </Text>
              )}
            </Card>

            {(fields.data?.length ?? 0) > 0 && (
              <Card padding="lg">
                <Title order={4} mb="md">
                  {t('users:form.customFields')}
                </Title>
                <SimpleGrid cols={{ base: 1, sm: 2 }}>
                  {[...(fields.data ?? [])]
                    .sort((a, b) => a.sortOrder - b.sortOrder)
                    .map((f) => (
                      <Detail key={f.id} label={f.label}>
                        {customValueLabel(f, values.data, t('common:yes'), t('common:no'))}
                      </Detail>
                    ))}
                </SimpleGrid>
              </Card>
            )}
          </Stack>
        </Grid.Col>
      </Grid>
      {canEdit && <SetPasswordModal user={user} opened={pwOpened} onClose={pw.close} />}
    </>
  );
}
