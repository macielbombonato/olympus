import { useState } from 'react';
import {
  ActionIcon,
  Alert,
  Badge,
  Button,
  Card,
  Checkbox,
  Code,
  Group,
  Loader,
  Modal,
  ScrollArea,
  SegmentedControl,
  SimpleGrid,
  Stack,
  Text,
  TextInput,
  Tooltip,
} from '@mantine/core';
import { useMutation, useQuery } from '@tanstack/react-query';
import {
  IconCloudUpload,
  IconPlayerPlay,
  IconPlayerStop,
  IconPlugConnected,
  IconRefresh,
  IconServer,
  IconShieldLock,
  IconTerminal2,
  IconTrash,
  IconUpload,
} from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { deploymentsApi } from '../../api/deployments';
import { queryClient, qk } from '../../api/queryClient';
import type { DeploymentSourceType, DeploymentStatus, ModuleDeployment } from '../../api/types';
import { RelativeTime } from '../../components/RelativeTime';
import { notifyError, notifySuccess } from '../../lib/notify';
import { InstallModuleModal } from './InstallModuleModal';
import { invalidateModuleQueries } from './moduleQueries';

function statusColor(status: DeploymentStatus): string {
  switch (status) {
    case 'RUNNING':
      return 'green';
    case 'INSTALLING':
    case 'UPDATING':
      return 'blue';
    case 'STOPPED':
      return 'gray';
    case 'FAILED':
      return 'red';
    case 'UNKNOWN':
      return 'yellow';
    default: {
      const _exhaustive: never = status;
      return _exhaustive;
    }
  }
}

function sourceLabel(source: DeploymentSourceType): string {
  switch (source) {
    case 'GIT':
      return 'Git';
    case 'ZIP':
      return 'ZIP';
    default: {
      const _exhaustive: never = source;
      return _exhaustive;
    }
  }
}

function LogsModal({ slug, onClose }: { slug: string | null; onClose: () => void }) {
  const { t } = useTranslation(['modules', 'common']);
  const [source, setSource] = useState<'job' | 'runtime'>('job');
  const { data, isLoading, isFetching, refetch } = useQuery({
    queryKey: qk.deploymentLogs(slug ?? '', source),
    queryFn: () => deploymentsApi.logs(slug!, source, 400),
    enabled: Boolean(slug),
    refetchInterval: (q) => (source === 'job' && q.state.data?.status === 'RUNNING' ? 3_000 : false),
  });

  return (
    <Modal
      opened={Boolean(slug)}
      onClose={onClose}
      title={t('modules:deploy.logs.title', { slug: slug ?? '' })}
      size="xl"
    >
      <Stack gap="sm">
        <Group justify="space-between">
          <SegmentedControl
            size="xs"
            value={source}
            onChange={(v) => setSource(v === 'runtime' ? 'runtime' : 'job')}
            data={[
              { value: 'job', label: t('modules:deploy.logs.buildTab') },
              { value: 'runtime', label: t('modules:deploy.logs.runtimeTab') },
            ]}
          />
          <Button
            size="xs"
            variant="default"
            leftSection={<IconRefresh size={14} />}
            loading={isFetching}
            onClick={() => void refetch()}
          >
            {t('common:actions.refresh')}
          </Button>
        </Group>
        {data?.error && (
          <Alert color="red" variant="light">
            <Text size="xs">{data.error}</Text>
          </Alert>
        )}
        <ScrollArea h={380} type="auto">
          {isLoading ? (
            <Group justify="center" p="xl">
              <Loader size="sm" />
            </Group>
          ) : (
            <Code block fz="xs" style={{ whiteSpace: 'pre-wrap', wordBreak: 'break-word' }}>
              {data?.logs || t('modules:deploy.logs.empty')}
            </Code>
          )}
        </ScrollArea>
      </Stack>
    </Modal>
  );
}

function UninstallModal({
  deployment,
  onClose,
}: {
  deployment: ModuleDeployment | null;
  onClose: () => void;
}) {
  const { t } = useTranslation(['modules', 'common']);
  const [purgeData, setPurgeData] = useState(false);
  const [unregister, setUnregister] = useState(true);
  const [confirmText, setConfirmText] = useState('');

  const uninstall = useMutation({
    mutationFn: () =>
      deploymentsApi.uninstall(deployment!.slug, {
        purgeData,
        confirm: purgeData ? confirmText.trim() : undefined,
        unregister,
      }),
    onSuccess: () => {
      notifySuccess(t('modules:deploy.toast.uninstalled', { slug: deployment!.slug }));
      void queryClient.invalidateQueries({ queryKey: qk.deployments });
      void invalidateModuleQueries();
      setPurgeData(false);
      setConfirmText('');
      onClose();
    },
    onError: (e) => notifyError(e),
  });

  const canConfirm = !purgeData || confirmText.trim() === deployment?.slug;

  return (
    <Modal
      opened={Boolean(deployment)}
      onClose={onClose}
      title={t('modules:deploy.uninstall.title', { slug: deployment?.slug ?? '' })}
    >
      <Stack gap="md">
        <Text size="sm">{t('modules:deploy.uninstall.description', { slug: deployment?.slug ?? '' })}</Text>
        <Checkbox
          label={t('modules:deploy.uninstall.unregisterLabel')}
          checked={unregister}
          onChange={(e) => setUnregister(e.currentTarget.checked)}
        />
        <Checkbox
          color="red"
          label={t('modules:deploy.uninstall.purgeDataLabel')}
          checked={purgeData}
          onChange={(e) => {
            setPurgeData(e.currentTarget.checked);
            if (!e.currentTarget.checked) setConfirmText('');
          }}
        />
        {purgeData && (
          <Alert color="red" variant="light">
            <Stack gap="xs">
              <Text size="xs" fw={600}>
                {t('modules:deploy.uninstall.purgeWarning', { slug: deployment?.slug ?? '' })}
              </Text>
              <TextInput
                size="xs"
                placeholder={deployment?.slug ?? ''}
                value={confirmText}
                onChange={(e) => setConfirmText(e.currentTarget.value)}
                aria-label={t('modules:deploy.uninstall.confirmInput')}
              />
            </Stack>
          </Alert>
        )}
        <Group justify="flex-end">
          <Button variant="default" onClick={onClose} disabled={uninstall.isPending}>
            {t('common:actions.cancel')}
          </Button>
          <Button color="red" disabled={!canConfirm} loading={uninstall.isPending} onClick={() => uninstall.mutate()}>
            {t('modules:deploy.actions.uninstall')}
          </Button>
        </Group>
      </Stack>
    </Modal>
  );
}

export function HostedModulesSection({
  installModalOpen,
  onOpenInstall,
  onCloseInstall,
}: {
  installModalOpen: boolean;
  onOpenInstall: () => void;
  onCloseInstall: () => void;
}) {
  const { t } = useTranslation(['modules', 'common']);
  const [updating, setUpdating] = useState<ModuleDeployment | null>(null);
  const [logsSlug, setLogsSlug] = useState<string | null>(null);
  const [uninstalling, setUninstalling] = useState<ModuleDeployment | null>(null);

  const statusQuery = useQuery({
    queryKey: qk.deployerStatus,
    queryFn: deploymentsApi.status,
    staleTime: 15_000,
  });

  const listQuery = useQuery({
    queryKey: qk.deployments,
    queryFn: deploymentsApi.list,
    enabled: statusQuery.data?.enabled === true,
    refetchInterval: (q) =>
      q.state.data?.some((d) => d.status === 'INSTALLING' || d.status === 'UPDATING') ? 4_000 : 30_000,
  });

  const startMut = useMutation({
    mutationFn: (slug: string) => deploymentsApi.start(slug),
    onSuccess: (d) => {
      notifySuccess(t('modules:deploy.toast.started', { slug: d.slug }));
      void queryClient.invalidateQueries({ queryKey: qk.deployments });
    },
    onError: (e) => notifyError(e),
  });

  const stopMut = useMutation({
    mutationFn: (slug: string) => deploymentsApi.stop(slug),
    onSuccess: (d) => {
      notifySuccess(t('modules:deploy.toast.stopped', { slug: d.slug }));
      void queryClient.invalidateQueries({ queryKey: qk.deployments });
    },
    onError: (e) => notifyError(e),
  });

  const syncMut = useMutation({
    mutationFn: (slug: string) => deploymentsApi.syncRegister(slug),
    onSuccess: (m) => {
      notifySuccess(t('modules:deploy.toast.synced', { name: m.name }));
      void queryClient.invalidateQueries({ queryKey: qk.deployments });
      void invalidateModuleQueries();
    },
    onError: (e) => notifyError(e),
  });

  const status = statusQuery.data;
  const deployments = listQuery.data ?? [];
  const deployerReady = Boolean(status?.enabled && status.reachable);

  return (
    <Stack gap="md" mt="xl">
      <Group justify="space-between" align="center" wrap="wrap">
        <Group gap="xs">
          <IconServer size={20} />
          <Text fw={700} size="lg">
            {t('modules:deploy.section.title')}
          </Text>
          <Badge size="xs" variant="light" color="grape" leftSection={<IconShieldLock size={10} />}>
            MODULE_DEPLOY
          </Badge>
        </Group>
        <Group gap="xs">
          <Tooltip label={t('common:actions.refresh')}>
            <ActionIcon
              variant="default"
              size="md"
              aria-label={t('common:actions.refresh')}
              loading={statusQuery.isFetching || listQuery.isFetching}
              onClick={() => {
                void statusQuery.refetch();
                if (status?.enabled) void listQuery.refetch();
              }}
            >
              <IconRefresh size={16} />
            </ActionIcon>
          </Tooltip>
          <Button
            size="xs"
            leftSection={<IconCloudUpload size={14} />}
            disabled={!deployerReady}
            onClick={onOpenInstall}
          >
            {t('modules:deploy.actions.installFromSource')}
          </Button>
        </Group>
      </Group>

      {status && !status.enabled && (
        <Alert color="blue" variant="light" title={t('modules:deploy.status.disabledTitle')}>
          <Text size="xs">{t('modules:deploy.status.disabledHelp')}</Text>
        </Alert>
      )}

      {status && status.enabled && !status.reachable && (
        <Alert color="orange" variant="light" title={t('modules:deploy.status.unreachableTitle')}>
          <Text size="xs">{status.message ?? t('modules:deploy.status.unreachableHelp')}</Text>
        </Alert>
      )}

      {status?.enabled && deployments.length === 0 && !listQuery.isLoading && (
        <Card padding="lg" withBorder>
          <Text size="sm" c="dimmed">
            {t('modules:deploy.section.empty')}
          </Text>
        </Card>
      )}

      {deployments.length > 0 && (
        <SimpleGrid cols={{ base: 1, md: 2, xl: 3 }}>
          {deployments.map((d) => {
            const busy = d.status === 'INSTALLING' || d.status === 'UPDATING';
            return (
              <Card key={d.id} padding="md" withBorder>
                <Group justify="space-between" align="flex-start" wrap="nowrap">
                  <Stack gap={2} style={{ minWidth: 0 }}>
                    <Group gap={6}>
                      <Text fw={700} truncate>
                        {d.slug}
                      </Text>
                      <Badge size="xs" variant="outline" color="gray">
                        {sourceLabel(d.sourceType)}
                      </Badge>
                    </Group>
                    {d.gitUrl && (
                      <Text size="xs" c="dimmed" truncate>
                        {d.gitUrl}
                        {d.gitRef ? ` (${d.gitRef})` : ''}
                      </Text>
                    )}
                    {d.archiveName && (
                      <Text size="xs" c="dimmed" truncate>
                        {d.archiveName}
                      </Text>
                    )}
                  </Stack>
                  <Badge color={statusColor(d.status)} variant="light" leftSection={busy ? <Loader size={10} /> : undefined}>
                    {t(`modules:deploy.statuses.${d.status}`)}
                  </Badge>
                </Group>

                {d.baseUrl && (
                  <Text size="xs" c="dimmed" mt="xs">
                    <Code fz="xs">{d.baseUrl}</Code>
                  </Text>
                )}

                {d.lastError && (
                  <Alert color="red" variant="light" mt="xs" p="xs">
                    <Text size="xs" lineClamp={3}>
                      {d.lastError}
                    </Text>
                  </Alert>
                )}

                {d.updatedAt && (
                  <Text size="xs" c="dimmed" mt="xs">
                    <RelativeTime value={d.updatedAt} size="xs" c="dimmed" />
                  </Text>
                )}

                <Group gap={6} mt="md" wrap="wrap">
                  <Button
                    size="compact-xs"
                    variant="light"
                    leftSection={<IconUpload size={12} />}
                    disabled={!deployerReady || busy}
                    onClick={() => setUpdating(d)}
                  >
                    {t('modules:deploy.actions.update')}
                  </Button>
                  {d.status === 'RUNNING' ? (
                    <Button
                      size="compact-xs"
                      variant="default"
                      leftSection={<IconPlayerStop size={12} />}
                      disabled={!deployerReady || busy || stopMut.isPending}
                      onClick={() => stopMut.mutate(d.slug)}
                    >
                      {t('modules:deploy.actions.stop')}
                    </Button>
                  ) : (
                    <Button
                      size="compact-xs"
                      variant="default"
                      leftSection={<IconPlayerPlay size={12} />}
                      disabled={!deployerReady || busy || startMut.isPending}
                      onClick={() => startMut.mutate(d.slug)}
                    >
                      {t('modules:deploy.actions.start')}
                    </Button>
                  )}
                  <Button
                    size="compact-xs"
                    variant="default"
                    leftSection={<IconTerminal2 size={12} />}
                    disabled={!deployerReady}
                    onClick={() => setLogsSlug(d.slug)}
                  >
                    {t('modules:deploy.actions.logs')}
                  </Button>
                  <Button
                    size="compact-xs"
                    variant="light"
                    color="teal"
                    leftSection={<IconPlugConnected size={12} />}
                    disabled={busy || syncMut.isPending}
                    onClick={() => syncMut.mutate(d.slug)}
                  >
                    {d.moduleId ? t('modules:deploy.actions.refreshCatalog') : t('modules:deploy.actions.registerCatalog')}
                  </Button>
                  <Button
                    size="compact-xs"
                    variant="subtle"
                    color="red"
                    leftSection={<IconTrash size={12} />}
                    disabled={!deployerReady || busy}
                    onClick={() => setUninstalling(d)}
                  >
                    {t('modules:deploy.actions.uninstall')}
                  </Button>
                </Group>
              </Card>
            );
          })}
        </SimpleGrid>
      )}

      <InstallModuleModal
        opened={installModalOpen || Boolean(updating)}
        existing={updating}
        onClose={() => {
          onCloseInstall();
          setUpdating(null);
        }}
        onStarted={(s) => setLogsSlug(s)}
      />
      <LogsModal slug={logsSlug} onClose={() => setLogsSlug(null)} />
      <UninstallModal deployment={uninstalling} onClose={() => setUninstalling(null)} />
    </Stack>
  );
}
