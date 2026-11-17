import { useState } from 'react';
import {
  Alert,
  Badge,
  Button,
  Card,
  Code,
  Group,
  Modal,
  SimpleGrid,
  Stack,
  Stepper,
  Text,
  TextInput,
  ThemeIcon,
  Title,
} from '@mantine/core';
import { useForm } from '@mantine/form';
import { IconAlertCircle, IconCircleCheck, IconCloudDownload, IconUsersGroup } from '@tabler/icons-react';
import { Link } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { getErrorMessage, getFieldErrors } from '../../api/errors';
import { registryApi } from '../../api/registry';
import type { Manifest, Module } from '../../api/types';
import { P } from '../../auth/permissions';
import { useAuth } from '../../auth/useAuth';
import { ModuleIcon } from '../../layout/iconMap';
import { notifyError, notifySuccess } from '../../lib/notify';
import { ModuleFields, moduleValidators, type ModuleFormValues } from './ModuleFields';
import { invalidateModuleQueries } from './moduleQueries';

function manifestUiUrl(m: Manifest): string {
  const legacy = (m as Manifest & { uiUrl?: string }).uiUrl;
  return m.ui?.url ?? legacy ?? '';
}

function ManifestPreview({ manifest }: { manifest: Manifest }) {
  const { t } = useTranslation(['modules', 'common']);
  return (
    <Card withBorder padding="md">
      <Group gap="sm" mb="sm">
        <ThemeIcon variant="light" size="lg">
          <ModuleIcon icon={manifest.ui?.icon} size={20} />
        </ThemeIcon>
        <div>
          <Title order={5}>{manifest.name}</Title>
          <Text size="xs" c="dimmed">
            <Code fz="xs">{manifest.key}</Code> {manifest.version && `· v${manifest.version}`}
          </Text>
        </div>
      </Group>
      {manifest.description && (
        <Text size="sm" c="dimmed" mb="sm">
          {manifest.description}
        </Text>
      )}
      <SimpleGrid cols={{ base: 1, sm: 3 }} spacing="md">
        <div>
          <Text size="xs" tt="uppercase" fw={700} c="dimmed" mb={4}>
            {t('modules:preview.permissions')} ({manifest.permissions?.length ?? 0})
          </Text>
          <Stack gap={4}>
            {manifest.permissions?.map((p) => (
              <div key={p.key}>
                <Code fz="xs">{p.key}</Code>
                {p.description && (
                  <Text size="xs" c="dimmed">
                    {p.description}
                  </Text>
                )}
              </div>
            ))}
          </Stack>
        </div>
        <div>
          <Text size="xs" tt="uppercase" fw={700} c="dimmed" mb={4}>
            {t('modules:preview.menu')} ({manifest.menu?.length ?? 0})
          </Text>
          <Stack gap={4}>
            {manifest.menu?.map((m) => (
              <Group key={m.path} gap={6} wrap="nowrap">
                <ModuleIcon icon={m.icon} size={14} />
                <Text size="sm">{m.label}</Text>
                {m.permission && (
                  <Badge size="xs" variant="outline">
                    {m.permission}
                  </Badge>
                )}
              </Group>
            ))}
          </Stack>
        </div>
        <div>
          <Text size="xs" tt="uppercase" fw={700} c="dimmed" mb={4}>
            {t('modules:preview.publicPaths')} ({manifest.publicPaths?.length ?? 0})
          </Text>
          <Stack gap={4}>
            {manifest.publicPaths?.map((p) => (
              <Code key={p} fz="xs">
                {p}
              </Code>
            ))}
          </Stack>
          {manifest.i18n && (
            <Text size="xs" c="dimmed" mt="sm">
              {t('modules:preview.languages')}: {Object.keys(manifest.i18n).join(', ')}
            </Text>
          )}
        </div>
      </SimpleGrid>
    </Card>
  );
}

export function RegisterModuleWizard({ opened, onClose }: { opened: boolean; onClose: () => void }) {
  const { t } = useTranslation(['modules', 'common']);
  return (
    <Modal opened={opened} onClose={onClose} size="xl" title={t('modules:wizard.title')} closeOnClickOutside={false}>
      {opened && <Wizard onClose={onClose} />}
    </Modal>
  );
}

function Wizard({ onClose }: { onClose: () => void }) {
  const { t } = useTranslation(['modules', 'common']);
  const { hasPermission } = useAuth();
  const [active, setActive] = useState(0);
  const [baseUrl, setBaseUrl] = useState('');
  const [baseUrlError, setBaseUrlError] = useState<string | null>(null);
  const [fetching, setFetching] = useState(false);
  const [manifest, setManifest] = useState<Manifest | null>(null);
  const [saving, setSaving] = useState(false);
  const [created, setCreated] = useState<Module | null>(null);

  const form = useForm<ModuleFormValues>({
    initialValues: {
      key: '',
      name: '',
      description: '',
      baseUrl: '',
      routePrefix: '',
      healthPath: '',
      uiUrl: '',
      icon: '',
      enabled: true,
    },
    validate: moduleValidators(t),
  });

  const fetchManifest = async () => {
    const url = baseUrl.trim().replace(/\/+$/, '');
    if (!/^https?:\/\/[^\s/]+/.test(url)) {
      setBaseUrlError(t('modules:validation.baseUrl'));
      return;
    }
    setBaseUrlError(null);
    setFetching(true);
    try {
      const m = await registryApi.previewManifest(url);
      setManifest(m);
      form.setValues({
        key: m.key ?? '',
        name: m.name ?? '',
        description: m.description ?? '',
        baseUrl: url,
        routePrefix: m.routePrefix ?? m.key ?? '',
        healthPath: m.healthPath ?? '/actuator/health',
        uiUrl: manifestUiUrl(m),
        icon: m.ui?.icon ?? '',
        enabled: true,
      });
    } catch (e) {
      setManifest(null);
      setBaseUrlError(getErrorMessage(e, t('modules:wizard.fetchError')));
    } finally {
      setFetching(false);
    }
  };

  const register = async () => {
    const v = form.validate();
    if (v.hasErrors) {
      setActive(1);
      return;
    }
    setSaving(true);
    try {
      const values = form.getValues();
      const m = await registryApi.create({
        key: values.key.trim(),
        name: values.name.trim(),
        description: values.description.trim() || null,
        version: manifest?.version ?? null,
        baseUrl: values.baseUrl.trim(),
        routePrefix: values.routePrefix.trim(),
        healthPath: values.healthPath.trim() || null,
        uiUrl: values.uiUrl.trim() || null,
        icon: values.icon.trim() || null,
        enabled: values.enabled,
        importManifest: true,
      });
      await invalidateModuleQueries();
      setCreated(m);
      setActive(3);
      notifySuccess(t('modules:toast.registered', { name: m.name }));
    } catch (e) {
      form.setErrors(getFieldErrors(e));
      if (Object.keys(getFieldErrors(e)).length) setActive(1);
      notifyError(e);
    } finally {
      setSaving(false);
    }
  };

  return (
    <Stack>
      <Stepper active={active} onStepClick={(s) => s < active && !created && setActive(s)} size="sm" allowNextStepsSelect={false}>
        <Stepper.Step label={t('modules:wizard.step1')} description={t('modules:wizard.step1Desc')}>
          <Stack mt="md">
            <Text size="sm" c="dimmed">
              {t('modules:wizard.step1Help')}
            </Text>
            <Group align="flex-start" wrap="nowrap">
              <TextInput
                style={{ flex: 1 }}
                label={t('modules:fields.baseUrl')}
                placeholder="http://example-module:8090"
                ff="monospace"
                data-autofocus
                value={baseUrl}
                error={baseUrlError}
                onChange={(e) => setBaseUrl(e.currentTarget.value)}
                onKeyDown={(e) => {
                  if (e.key === 'Enter') {
                    e.preventDefault();
                    void fetchManifest();
                  }
                }}
              />
              <Button mt={25} onClick={() => void fetchManifest()} loading={fetching} leftSection={<IconCloudDownload size={16} />}>
                {t('modules:wizard.fetch')}
              </Button>
            </Group>
            {manifest && <ManifestPreview manifest={manifest} />}
          </Stack>
        </Stepper.Step>

        <Stepper.Step label={t('modules:wizard.step2')} description={t('modules:wizard.step2Desc')}>
          <Stack mt="md">
            <ModuleFields form={form} editing={false} />
          </Stack>
        </Stepper.Step>

        <Stepper.Step label={t('modules:wizard.step3')} description={t('modules:wizard.step3Desc')}>
          <Stack mt="md">
            <Alert variant="light" icon={<IconAlertCircle size={18} />}>
              {t('modules:wizard.confirmHelp')}
            </Alert>
            <Card withBorder>
              <SimpleGrid cols={{ base: 1, sm: 2 }} spacing="xs">
                {(['key', 'name', 'baseUrl', 'routePrefix', 'healthPath', 'uiUrl', 'icon'] as const).map((k) => (
                  <div key={k}>
                    <Text size="xs" tt="uppercase" fw={700} c="dimmed">
                      {t(`modules:fields.${k}`)}
                    </Text>
                    <Text size="sm" ff={k === 'name' ? undefined : 'monospace'}>
                      {form.values[k] || '—'}
                    </Text>
                  </div>
                ))}
                <div>
                  <Text size="xs" tt="uppercase" fw={700} c="dimmed">
                    {t('modules:fields.enabled')}
                  </Text>
                  <Text size="sm">{form.values.enabled ? t('common:yes') : t('common:no')}</Text>
                </div>
              </SimpleGrid>
            </Card>
          </Stack>
        </Stepper.Step>

        <Stepper.Completed>
          <Stack align="center" mt="lg" gap="sm" ta="center">
            <ThemeIcon size={64} radius="xl" color="teal" variant="light">
              <IconCircleCheck size={36} />
            </ThemeIcon>
            <Title order={3}>{t('modules:wizard.doneTitle', { name: created?.name ?? '' })}</Title>
            <Text c="dimmed" maw={480}>
              {t('modules:wizard.doneDescription')}
            </Text>
            <Group mt="sm">
              {hasPermission(P.GROUP_EDIT) && (
                <Button component={Link} to="/groups" variant="light" leftSection={<IconUsersGroup size={16} />} onClick={onClose}>
                  {t('modules:wizard.grantPermissions')}
                </Button>
              )}
              <Button onClick={onClose}>{t('common:actions.close')}</Button>
            </Group>
          </Stack>
        </Stepper.Completed>
      </Stepper>

      {active < 3 && (
        <Group justify="space-between" mt="md">
          <Button variant="default" onClick={active === 0 ? onClose : () => setActive((a) => a - 1)}>
            {active === 0 ? t('common:actions.cancel') : t('common:actions.back')}
          </Button>
          {active === 0 && (
            <Button onClick={() => setActive(1)} disabled={!manifest}>
              {t('common:actions.next')}
            </Button>
          )}
          {active === 1 && (
            <Button onClick={() => !form.validate().hasErrors && setActive(2)}>{t('common:actions.next')}</Button>
          )}
          {active === 2 && (
            <Button onClick={() => void register()} loading={saving}>
              {t('modules:wizard.register')}
            </Button>
          )}
        </Group>
      )}
    </Stack>
  );
}
