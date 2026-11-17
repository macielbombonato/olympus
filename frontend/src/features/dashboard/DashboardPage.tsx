import type { ReactNode } from 'react';
import {
  Anchor,
  Button,
  Card,
  Group,
  SimpleGrid,
  Skeleton,
  Stack,
  Text,
  ThemeIcon,
  Title,
  Tooltip,
} from '@mantine/core';
import { useQuery } from '@tanstack/react-query';
import {
  IconApps,
  IconArrowRight,
  IconBuildingSkyscraper,
  IconHeartbeat,
  IconHistory,
  IconUsers,
  IconUsersGroup,
} from '@tabler/icons-react';
import { Link } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { groupsApi, tenantsApi, usersApi } from '../../api/auth';
import { coreApi } from '../../api/core';
import { qk } from '../../api/queryClient';
import { registryApi } from '../../api/registry';
import { P } from '../../auth/permissions';
import { useMe } from '../../auth/useAuth';
import { AdSlot } from '../../components/AdSlot';
import { Empty } from '../../components/Empty';
import { PageHeader } from '../../components/PageHeader';
import { formatDateTime, RelativeTime } from '../../components/RelativeTime';
import { HealthBadge } from '../../components/StatusBadge';
import { UserAvatar } from '../../components/UserAvatar';
import { ModuleIcon } from '../../layout/iconMap';
import { ActionBadge } from '../audit/auditUi';

function StatCard({
  label,
  value,
  icon,
  color,
  to,
  loading,
  hint,
}: {
  label: string;
  value: ReactNode;
  icon: ReactNode;
  color: string;
  to: string;
  loading: boolean;
  hint?: ReactNode;
}) {
  return (
    <Card component={Link} to={to} padding="lg" style={{ textDecoration: 'none' }} aria-label={label}>
      <Group justify="space-between" align="flex-start" wrap="nowrap">
        <div>
          <Text size="xs" tt="uppercase" fw={700} c="dimmed">
            {label}
          </Text>
          {loading ? <Skeleton height={30} width={60} mt={8} /> : <Text fz={30} fw={750} lh={1.3}>{value}</Text>}
          {hint && (
            <Text size="xs" c="dimmed" mt={2}>
              {hint}
            </Text>
          )}
        </div>
        <ThemeIcon variant="light" color={color} size={44} radius="md">
          {icon}
        </ThemeIcon>
      </Group>
    </Card>
  );
}

export function DashboardPage() {
  const { t } = useTranslation(['dashboard', 'common']);
  const { me, hasPermission } = useMe();
  const can = {
    users: hasPermission(P.USER_LIST),
    groups: hasPermission(P.GROUP_LIST),
    tenants: hasPermission(P.TENANT_LIST),
    modules: hasPermission(P.MODULE_LIST),
    audit: hasPermission(P.AUDIT_LIST),
  };

  const users = useQuery({
    queryKey: qk.users({ size: 1, dashboard: true }),
    queryFn: () => usersApi.list({ page: 0, size: 1 }),
    enabled: can.users,
  });
  const groups = useQuery({
    queryKey: qk.groups({ size: 1, dashboard: true }),
    queryFn: () => groupsApi.list({ page: 0, size: 1 }),
    enabled: can.groups,
  });
  const tenants = useQuery({
    queryKey: qk.tenants({ size: 1, dashboard: true }),
    queryFn: () => tenantsApi.list({ page: 0, size: 1 }),
    enabled: can.tenants,
  });
  const modules = useQuery({ queryKey: qk.modules, queryFn: registryApi.modules, enabled: can.modules });
  const audit = useQuery({
    queryKey: qk.audit({ size: 8, dashboard: true }),
    queryFn: () => coreApi.audit({ page: 0, size: 8 }),
    enabled: can.audit,
  });

  const up = modules.data?.filter((m) => m.healthStatus === 'UP').length ?? 0;
  const down = modules.data?.filter((m) => m.healthStatus === 'DOWN').length ?? 0;
  const hour = new Date().getHours();
  const greeting = hour < 12 ? t('dashboard:greeting.morning') : hour < 18 ? t('dashboard:greeting.afternoon') : t('dashboard:greeting.evening');

  return (
    <>
      <PageHeader title={t('dashboard:title')} description={t('dashboard:description')} breadcrumbs={[]} />
      <Stack gap="lg">
        <Card
          padding="xl"
          style={{
            background:
              'linear-gradient(120deg, var(--mantine-primary-color-light) 0%, transparent 70%), var(--mantine-color-body)',
          }}
        >
          <Group justify="space-between" wrap="wrap" gap="md">
            <Group wrap="nowrap" gap="md">
              <UserAvatar name={me.name} fileId={me.avatarFileId} size={64} radius="xl" />
              <div>
                <Title order={3}>
                  {greeting}, {me.name.split(' ')[0]}!
                </Title>
                <Text c="dimmed" size="sm">
                  {t('dashboard:welcome.tenant', { tenant: me.tenant.name })}
                  {' · '}
                  {me.lastSignInAt ? (
                    <>
                      {t('dashboard:welcome.lastSignIn')} <RelativeTime value={me.lastSignInAt} size="sm" />
                      {me.lastSignInIp ? ` (${me.lastSignInIp})` : ''}
                    </>
                  ) : (
                    t('dashboard:welcome.firstSignIn')
                  )}
                </Text>
              </div>
            </Group>
            <Button component={Link} to="/profile" variant="light" rightSection={<IconArrowRight size={16} />}>
              {t('dashboard:welcome.profile')}
            </Button>
          </Group>
        </Card>

        {(can.users || can.groups || can.tenants || can.modules) && (
          <SimpleGrid cols={{ base: 1, xs: 2, lg: 4 }}>
            {can.users && (
              <StatCard
                label={t('dashboard:stats.users')}
                value={users.data?.totalElements ?? '—'}
                icon={<IconUsers size={24} />}
                color="blue"
                to="/users"
                loading={users.isLoading}
              />
            )}
            {can.groups && (
              <StatCard
                label={t('dashboard:stats.groups')}
                value={groups.data?.totalElements ?? '—'}
                icon={<IconUsersGroup size={24} />}
                color="grape"
                to="/groups"
                loading={groups.isLoading}
              />
            )}
            {can.tenants && (
              <StatCard
                label={t('dashboard:stats.tenants')}
                value={tenants.data?.totalElements ?? '—'}
                icon={<IconBuildingSkyscraper size={24} />}
                color="orange"
                to="/tenants"
                loading={tenants.isLoading}
              />
            )}
            {can.modules && (
              <StatCard
                label={t('dashboard:stats.modules')}
                value={
                  <Group gap={6} align="baseline" component="span">
                    <Text span fz={30} fw={750} c="teal">
                      {up}
                    </Text>
                    <Text span c="dimmed" fz="lg">
                      /
                    </Text>
                    <Text span fz={30} fw={750} c={down ? 'red' : 'dimmed'}>
                      {down}
                    </Text>
                  </Group>
                }
                hint={t('dashboard:stats.modulesHint')}
                icon={<IconApps size={24} />}
                color="teal"
                to="/modules"
                loading={modules.isLoading}
              />
            )}
          </SimpleGrid>
        )}

        <SimpleGrid cols={{ base: 1, lg: can.audit && can.modules ? 2 : 1 }}>
          {can.audit && (
            <Card padding="lg">
              <Group justify="space-between" mb="md">
                <Group gap="xs">
                  <IconHistory size={20} />
                  <Title order={4}>{t('dashboard:audit.title')}</Title>
                </Group>
                <Anchor component={Link} to="/audit" size="sm">
                  {t('common:actions.viewAll')}
                </Anchor>
              </Group>
              {audit.isLoading ? (
                <Stack gap="sm">
                  {Array.from({ length: 5 }).map((_, i) => (
                    <Skeleton key={i} height={36} />
                  ))}
                </Stack>
              ) : audit.data?.content.length ? (
                <Stack gap="xs">
                  {audit.data.content.map((ev) => (
                    <Group key={ev.id} justify="space-between" wrap="nowrap" gap="sm">
                      <Group gap="sm" wrap="nowrap" style={{ minWidth: 0 }}>
                        <ActionBadge action={ev.action} />
                        <Text size="sm" truncate>
                          <Text span fw={600}>
                            {ev.actorUsername ?? t('dashboard:audit.system')}
                          </Text>{' '}
                          · {ev.entity}
                          {ev.entityId ? ` #${ev.entityId.slice(0, 8)}` : ''}
                        </Text>
                      </Group>
                      <RelativeTime value={ev.occurredAt} size="xs" c="dimmed" style={{ whiteSpace: 'nowrap' }} />
                    </Group>
                  ))}
                </Stack>
              ) : (
                <Empty title={t('dashboard:audit.empty')} icon={<IconHistory size={26} />} />
              )}
            </Card>
          )}

          {can.modules && (
            <Card padding="lg">
              <Group justify="space-between" mb="md">
                <Group gap="xs">
                  <IconHeartbeat size={20} />
                  <Title order={4}>{t('dashboard:modules.title')}</Title>
                </Group>
                <Anchor component={Link} to="/modules" size="sm">
                  {t('common:actions.manage')}
                </Anchor>
              </Group>
              {modules.isLoading ? (
                <Stack gap="sm">
                  {Array.from({ length: 3 }).map((_, i) => (
                    <Skeleton key={i} height={40} />
                  ))}
                </Stack>
              ) : modules.data?.length ? (
                <Stack gap="sm">
                  {modules.data.map((m) => (
                    <Group key={m.id} justify="space-between" wrap="nowrap">
                      <Group gap="sm" wrap="nowrap" style={{ minWidth: 0 }}>
                        <ThemeIcon variant="light" color={m.enabled ? undefined : 'gray'}>
                          <ModuleIcon icon={m.icon} size={18} />
                        </ThemeIcon>
                        <div style={{ minWidth: 0 }}>
                          <Text size="sm" fw={600} truncate>
                            {m.name}
                          </Text>
                          <Text size="xs" c="dimmed">
                            {m.enabled ? t('common:status.enabled') : t('common:status.disabled')}
                            {m.version ? ` · v${m.version}` : ''}
                          </Text>
                        </div>
                      </Group>
                      <Tooltip
                        label={m.lastHealthError ?? `${t('dashboard:modules.lastCheck')}: ${formatDateTime(m.lastHealthCheckAt)}`}
                        disabled={!m.lastHealthError && !m.lastHealthCheckAt}
                        multiline
                        maw={320}
                      >
                        <span>
                          <HealthBadge status={m.healthStatus} />
                        </span>
                      </Tooltip>
                    </Group>
                  ))}
                </Stack>
              ) : (
                <Empty
                  title={t('dashboard:modules.empty')}
                  icon={<IconApps size={26} />}
                  action={
                    hasPermission(P.MODULE_MANAGE) ? (
                      <Button component={Link} to="/modules?register=1" variant="light" size="xs">
                        {t('dashboard:modules.register')}
                      </Button>
                    ) : undefined
                  }
                />
              )}
            </Card>
          )}
        </SimpleGrid>

        <AdSlot tenant={me.tenant} />
      </Stack>
    </>
  );
}
