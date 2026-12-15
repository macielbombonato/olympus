import { useState } from 'react';
import {
  ActionIcon,
  Badge,
  Button,
  Card,
  Code,
  Collapse,
  Group,
  Loader,
  Menu,
  SimpleGrid,
  Skeleton,
  Stack,
  Switch,
  Text,
  ThemeIcon,
  Tooltip,
  UnstyledButton,
} from '@mantine/core';
import { useMutation, useQuery } from '@tanstack/react-query';
import {
  IconApps,
  IconChevronDown,
  IconChevronRight,
  IconCloudUpload,
  IconDots,
  IconExternalLink,
  IconHeartbeat,
  IconPencil,
  IconPlus,
  IconRefresh,
  IconTrash,
} from '@tabler/icons-react';
import { Link, useSearchParams } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { deploymentsApi } from '../../api/deployments';
import { qk } from '../../api/queryClient';
import { registryApi } from '../../api/registry';
import type { Module } from '../../api/types';
import { P } from '../../auth/permissions';
import { useAuth } from '../../auth/useAuth';
import { confirmAction } from '../../components/confirm';
import { Empty } from '../../components/Empty';
import { PageHeader } from '../../components/PageHeader';
import { formatDateTime, RelativeTime } from '../../components/RelativeTime';
import { SearchInput } from '../../components/SearchInput';
import { HealthBadge } from '../../components/StatusBadge';
import { ModuleIcon } from '../../layout/iconMap';
import { notifyError, notifySuccess } from '../../lib/notify';
import { EditModuleModal } from './EditModuleModal';
import { HostedModulesSection } from './HostedModulesSection';
import { invalidateModuleQueries } from './moduleQueries';
import { RegisterModuleWizard } from './RegisterModuleWizard';

function ModuleCard({ module, canManage, onEdit }: { module: Module; canManage: boolean; onEdit: (m: Module) => void }) {
  const { t } = useTranslation(['modules', 'common']);
  const [detailsOpen, setDetailsOpen] = useState(false);

  const onDone = (msg: string) => () => {
    notifySuccess(msg);
    void invalidateModuleQueries();
  };
  const toggle = useMutation({
    mutationFn: () => (module.enabled ? registryApi.disable(module.id) : registryApi.enable(module.id)),
    onSuccess: (m) => onDone(m.enabled ? t('modules:toast.enabled', { name: m.name }) : t('modules:toast.disabled', { name: m.name }))(),
    onError: (e) => notifyError(e),
  });
  const refresh = useMutation({
    mutationFn: () => registryApi.refreshManifest(module.id),
    onSuccess: (m) => onDone(t('modules:toast.manifestRefreshed', { name: m.name }))(),
    onError: (e) => notifyError(e),
  });
  const health = useMutation({
    mutationFn: () => registryApi.healthCheck(module.id),
    onSuccess: (m) => {
      void invalidateModuleQueries();
      if (m.healthStatus === 'UP') notifySuccess(t('modules:toast.healthUp', { name: m.name }));
      else notifyError(new Error(m.lastHealthError ?? t('modules:toast.healthDown', { name: m.name })));
    },
    onError: (e) => notifyError(e),
  });
  const remove = useMutation({
    mutationFn: () => registryApi.remove(module.id),
    onSuccess: onDone(t('modules:toast.deleted', { name: module.name })),
    onError: (e) => notifyError(e),
  });

  const healthTooltip = [
    module.lastHealthCheckAt ? `${t('modules:card.lastChecked')}: ${formatDateTime(module.lastHealthCheckAt)}` : t('modules:card.neverChecked'),
    module.lastHealthError,
  ]
    .filter(Boolean)
    .join(' — ');

  return (
    <Card padding="lg" style={{ opacity: module.enabled ? 1 : 0.75 }}>
      <Group justify="space-between" align="flex-start" wrap="nowrap">
        <Group gap="sm" wrap="nowrap" style={{ minWidth: 0 }}>
          <ThemeIcon size={44} radius="md" variant="light" color={module.enabled ? undefined : 'gray'}>
            <ModuleIcon icon={module.icon} size={24} />
          </ThemeIcon>
          <div style={{ minWidth: 0 }}>
            <Group gap={6} wrap="nowrap">
              <Text fw={700} truncate>
                {module.name}
              </Text>
              {module.version && (
                <Badge size="xs" variant="outline" color="gray">
                  v{module.version}
                </Badge>
              )}
            </Group>
            <Code fz="xs">{module.key}</Code>
          </div>
        </Group>
        {canManage && (
          <Menu position="bottom-end" shadow="md" withinPortal>
            <Menu.Target>
              <ActionIcon variant="subtle" color="gray" aria-label={t('common:actions.more', { name: module.name })}>
                <IconDots size={18} />
              </ActionIcon>
            </Menu.Target>
            <Menu.Dropdown>
              <Menu.Item leftSection={<IconPencil size={16} />} onClick={() => onEdit(module)}>
                {t('common:actions.edit')}
              </Menu.Item>
              <Menu.Item leftSection={<IconRefresh size={16} />} onClick={() => refresh.mutate()} disabled={refresh.isPending}>
                {t('modules:card.refreshManifest')}
              </Menu.Item>
              <Menu.Item leftSection={<IconHeartbeat size={16} />} onClick={() => health.mutate()} disabled={health.isPending}>
                {t('modules:card.healthCheck')}
              </Menu.Item>
              <Menu.Divider />
              <Menu.Item
                color="red"
                leftSection={<IconTrash size={16} />}
                onClick={() =>
                  confirmAction({
                    title: t('modules:confirm.deleteTitle'),
                    message: t('modules:confirm.deleteMessage', { name: module.name }),
                    confirmLabel: t('common:actions.delete'),
                    danger: true,
                    onConfirm: () => remove.mutateAsync(),
                  })
                }
              >
                {t('common:actions.delete')}
              </Menu.Item>
            </Menu.Dropdown>
          </Menu>
        )}
      </Group>

      {module.description && (
        <Text size="sm" c="dimmed" mt="sm" lineClamp={2}>
          {module.description}
        </Text>
      )}

      <Stack gap={6} mt="md">
        <Group gap="xs" wrap="nowrap">
          <Text size="xs" c="dimmed" w={90}>
            {t('modules:fields.routePrefix')}
          </Text>
          <Code fz="xs">/api/modules/{module.routePrefix}</Code>
        </Group>
        <Group gap="xs" wrap="nowrap">
          <Text size="xs" c="dimmed" w={90}>
            {t('modules:fields.baseUrl')}
          </Text>
          <Code fz="xs" style={{ overflow: 'hidden', textOverflow: 'ellipsis' }}>
            {module.baseUrl}
          </Code>
        </Group>
      </Stack>

      <Group justify="space-between" mt="md" wrap="wrap" gap="xs">
        <Group gap="xs">
          <Tooltip label={healthTooltip} multiline maw={320}>
            <span>
              <HealthBadge status={module.healthStatus} />
            </span>
          </Tooltip>
          {module.lastHealthCheckAt && <RelativeTime value={module.lastHealthCheckAt} size="xs" c="dimmed" />}
          {health.isPending && <Loader size={12} />}
        </Group>
        <Switch
          label={module.enabled ? t('common:status.enabled') : t('common:status.disabled')}
          checked={module.enabled}
          disabled={!canManage || toggle.isPending}
          onChange={() => toggle.mutate()}
          aria-label={t('modules:card.toggle', { name: module.name })}
        />
      </Group>

      <UnstyledButton mt="md" onClick={() => setDetailsOpen((o) => !o)} aria-expanded={detailsOpen}>
        <Group gap={4}>
          {detailsOpen ? <IconChevronDown size={14} /> : <IconChevronRight size={14} />}
          <Text size="xs" c="dimmed">
            {t('modules:card.details', { permissions: module.permissions.length, menu: module.menuItems.length })}
          </Text>
        </Group>
      </UnstyledButton>
      <Collapse expanded={detailsOpen}>
        <Stack gap="xs" mt="xs">
          {module.permissions.length > 0 && (
            <Group gap={4}>
              {module.permissions.map((p) => (
                <Tooltip key={p.key} label={p.description} disabled={!p.description}>
                  <Code fz="xs">{p.key}</Code>
                </Tooltip>
              ))}
            </Group>
          )}
          {module.menuItems.length > 0 && (
            <Group gap={6}>
              {module.menuItems.map((mi) => (
                <Button
                  key={mi.path}
                  size="compact-xs"
                  variant="light"
                  component={Link}
                  to={`/m/${module.key}/${mi.path.replace(/^\/+/, '')}`}
                  leftSection={<ModuleIcon icon={mi.icon} size={12} />}
                  rightSection={<IconExternalLink size={10} />}
                  disabled={!module.enabled}
                >
                  {mi.label}
                </Button>
              ))}
            </Group>
          )}
          {module.uiUrl && (
            <Text size="xs" c="dimmed">
              UI: <Code fz="xs">{module.uiUrl}</Code>
            </Text>
          )}
        </Stack>
      </Collapse>
    </Card>
  );
}

export function ModulesPage() {
  const { t } = useTranslation(['modules', 'common']);
  const { hasPermission } = useAuth();
  const canManage = hasPermission(P.MODULE_MANAGE);
  const canDeploy = hasPermission(P.MODULE_DEPLOY);
  const { data: deployerStatus } = useQuery({
    queryKey: qk.deployerStatus,
    queryFn: deploymentsApi.status,
    enabled: canDeploy,
    staleTime: 15_000,
  });
  const deployerReady = Boolean(deployerStatus?.enabled && deployerStatus.reachable);
  const { data, isLoading, refetch, isFetching } = useQuery({ queryKey: qk.modules, queryFn: registryApi.modules, refetchInterval: 30_000 });
  const [params, setParams] = useSearchParams();
  const [wizardOpen, setWizardOpen] = useState(params.get('register') === '1' && canManage);
  const [installOpen, setInstallOpen] = useState(false);
  const [editing, setEditing] = useState<Module | null>(null);
  const [search, setSearch] = useState('');

  const closeWizard = () => {
    setWizardOpen(false);
    if (params.has('register')) {
      params.delete('register');
      setParams(params, { replace: true });
    }
  };

  const needle = search.trim().toLowerCase();
  const modules = (data ?? [])
    .filter((m) => !needle || m.name.toLowerCase().includes(needle) || m.key.toLowerCase().includes(needle))
    .sort((a, b) => a.name.localeCompare(b.name));

  return (
    <>
      <PageHeader
        title={t('modules:list.title')}
        description={t('modules:list.description')}
        breadcrumbs={[{ label: t('common:nav.platform') }, { label: t('modules:list.title') }]}
        actions={
          <>
            <Tooltip label={t('common:actions.refresh')}>
              <ActionIcon variant="default" size="lg" onClick={() => void refetch()} loading={isFetching} aria-label={t('common:actions.refresh')}>
                <IconRefresh size={18} />
              </ActionIcon>
            </Tooltip>
            {canDeploy && (
              <Tooltip
                label={deployerStatus?.enabled ? t('modules:deploy.status.unreachableTitle') : t('modules:deploy.status.disabledTitle')}
                disabled={deployerReady}
              >
                <span>
                  <Button
                    variant="light"
                    leftSection={<IconCloudUpload size={16} />}
                    disabled={!deployerReady}
                    onClick={() => setInstallOpen(true)}
                  >
                    {t('modules:deploy.actions.installFromSource')}
                  </Button>
                </span>
              </Tooltip>
            )}
            {canManage && (
              <Button leftSection={<IconPlus size={16} />} onClick={() => setWizardOpen(true)}>
                {t('modules:list.register')}
              </Button>
            )}
          </>
        }
      />
      {(data?.length ?? 0) > 3 && (
        <Group mb="md">
          <SearchInput value={search} onChange={setSearch} placeholder={t('modules:list.search')} w={{ base: '100%', sm: 360 }} />
        </Group>
      )}
      {isLoading ? (
        <SimpleGrid cols={{ base: 1, md: 2, xl: 3 }}>
          {Array.from({ length: 3 }).map((_, i) => (
            <Skeleton key={i} height={240} radius="lg" />
          ))}
        </SimpleGrid>
      ) : modules.length === 0 ? (
        <Card padding="xl">
          <Empty
            icon={<IconApps size={28} />}
            title={search ? t('common:table.noResults') : t('modules:list.empty')}
            description={search ? undefined : t('modules:list.emptyHint')}
            action={
              canManage && !search ? (
                <Button leftSection={<IconPlus size={16} />} onClick={() => setWizardOpen(true)}>
                  {t('modules:list.register')}
                </Button>
              ) : undefined
            }
          />
        </Card>
      ) : (
        <SimpleGrid cols={{ base: 1, md: 2, xl: 3 }}>
          {modules.map((m) => (
            <ModuleCard key={m.id} module={m} canManage={canManage} onEdit={setEditing} />
          ))}
        </SimpleGrid>
      )}
      {canDeploy && (
        <HostedModulesSection
          installModalOpen={installOpen}
          onOpenInstall={() => setInstallOpen(true)}
          onCloseInstall={() => setInstallOpen(false)}
        />
      )}
      {canManage && <RegisterModuleWizard opened={wizardOpen} onClose={closeWizard} />}
      <EditModuleModal module={editing} onClose={() => setEditing(null)} />
    </>
  );
}
