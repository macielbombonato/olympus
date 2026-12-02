import { useMemo, useState } from 'react';
import {
  ActionIcon,
  Button,
  CopyButton,
  Fieldset,
  Group,
  Modal,
  PasswordInput,
  Select,
  SimpleGrid,
  Stack,
  Switch,
  Text,
  TextInput,
  Tooltip,
} from '@mantine/core';
import { useForm } from '@mantine/form';
import { useQuery } from '@tanstack/react-query';
import { IconCheck, IconCopy } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { authApi } from '../../api/auth';
import { getFieldErrors } from '../../api/errors';
import { qk, queryClient } from '../../api/queryClient';
import { ssoApi } from '../../api/sso';
import { SSO_PROVIDER_TYPES, type SsoProvider } from '../../api/types';
import { P } from '../../auth/permissions';
import { useAuth } from '../../auth/useAuth';
import { notifyError, notifySuccess } from '../../lib/notify';
import { initialValues, isHttpUrl, SSO_KEY_PATTERN, tenantSelectOptions, toRequest, type SsoFormValues } from './ssoForm';

export function SsoProviderModal({
  provider,
  opened,
  onClose,
}: {
  provider: SsoProvider | null;
  opened: boolean;
  onClose: () => void;
}) {
  const { t } = useTranslation('sso');
  return (
    <Modal
      opened={opened}
      onClose={onClose}
      size="lg"
      title={provider ? t('modal.editTitle', { name: provider.displayName }) : t('modal.createTitle')}
    >
      {opened && <SsoProviderForm key={provider?.id ?? 'new'} provider={provider} onClose={onClose} />}
    </Modal>
  );
}

function RedirectUri({ value }: { value: string }) {
  const { t } = useTranslation('sso');
  return (
    <TextInput
      label={t('fields.redirectUri')}
      description={t('fields.redirectUriHelp')}
      value={value}
      readOnly
      styles={{ input: { fontFamily: 'var(--mantine-font-family-monospace)' } }}
      rightSection={
        <CopyButton value={value}>
          {({ copied, copy }) => (
            <Tooltip label={copied ? t('copy.done') : t('copy.action')} withArrow>
              <ActionIcon variant="subtle" color={copied ? 'teal' : 'gray'} onClick={copy} aria-label={t('copy.action')}>
                {copied ? <IconCheck size={16} /> : <IconCopy size={16} />}
              </ActionIcon>
            </Tooltip>
          )}
        </CopyButton>
      }
    />
  );
}

function SsoProviderForm({ provider, onClose }: { provider: SsoProvider | null; onClose: () => void }) {
  const { t } = useTranslation(['sso', 'common']);
  const { me, hasPermission } = useAuth();
  const canGlobal = hasPermission(P.SSO_GLOBAL_MANAGE);
  const readOnly = provider !== null && !provider.editable;
  const [saving, setSaving] = useState(false);
  const tenantsQuery = useQuery({ queryKey: qk.myTenants, queryFn: authApi.myTenants });

  const tenantOptions = useMemo(() => {
    const options = tenantSelectOptions(tenantsQuery.data ?? []);
    if (provider?.tenantId && !options.some((o) => o.value === provider.tenantId)) {
      options.unshift({ value: provider.tenantId, label: provider.tenantName ?? provider.tenantId });
    }
    return options;
  }, [tenantsQuery.data, provider]);

  const form = useForm<SsoFormValues>({
    initialValues: initialValues(provider, canGlobal, me?.tenant.id ?? null),
    validate: {
      key: (v) => (SSO_KEY_PATTERN.test(v.trim()) ? null : t('sso:validation.key')),
      displayName: (v) => (v.trim() ? null : t('sso:validation.required')),
      issuerUri: (v) => (isHttpUrl(v) ? null : t('sso:validation.url')),
      clientId: (v) => (v.trim() ? null : t('sso:validation.required')),
      tenantId: (v, values) => (values.global || v ? null : t('sso:validation.tenant')),
    },
  });

  const submit = form.onSubmit(async (values) => {
    setSaving(true);
    try {
      const body = toRequest(values);
      const saved = provider ? await ssoApi.update(provider.id, body) : await ssoApi.create(body);
      await queryClient.invalidateQueries({ queryKey: qk.ssoProviders });
      void queryClient.invalidateQueries({ queryKey: ['public-sso'] });
      notifySuccess(
        provider
          ? t('sso:toast.updated', { name: saved.displayName })
          : t('sso:toast.created', { name: saved.displayName }),
      );
      onClose();
    } catch (e) {
      form.setErrors(getFieldErrors(e));
      notifyError(e);
    } finally {
      setSaving(false);
    }
  });

  const secretHelp = !provider
    ? t('sso:fields.clientSecretNew')
    : provider.clientSecretSet
      ? t('sso:fields.clientSecretKeep')
      : t('sso:fields.clientSecretMissing');

  return (
    <form onSubmit={submit} noValidate>
      <Stack>
        {readOnly && (
          <Text size="sm" c="orange">
            {t('sso:list.readOnly')}
          </Text>
        )}
        <Fieldset variant="unstyled" disabled={readOnly}>
          <Stack>
            <SimpleGrid cols={{ base: 1, sm: 2 }}>
              <TextInput
                label={t('sso:fields.key')}
                description={t('sso:fields.keyHelp')}
                required
                data-autofocus
                {...form.getInputProps('key')}
              />
              <TextInput
                label={t('sso:fields.displayName')}
                description={t('sso:fields.displayNameHelp')}
                required
                {...form.getInputProps('displayName')}
              />
            </SimpleGrid>
            <SimpleGrid cols={{ base: 1, sm: 2 }}>
              <Select
                label={t('sso:fields.type')}
                data={[...SSO_PROVIDER_TYPES]}
                allowDeselect={false}
                {...form.getInputProps('type')}
              />
              <TextInput
                label={t('sso:fields.issuerUri')}
                description={t('sso:fields.issuerHelp')}
                placeholder="https://accounts.google.com"
                required
                {...form.getInputProps('issuerUri')}
              />
            </SimpleGrid>
            <SimpleGrid cols={{ base: 1, sm: 2 }}>
              <TextInput label={t('sso:fields.clientId')} required {...form.getInputProps('clientId')} />
              <PasswordInput
                label={t('sso:fields.clientSecret')}
                description={secretHelp}
                autoComplete="new-password"
                {...form.getInputProps('clientSecret')}
              />
            </SimpleGrid>
            <SimpleGrid cols={{ base: 1, sm: 2 }}>
              <TextInput
                label={t('sso:fields.scopes')}
                description={t('sso:fields.scopesHelp')}
                {...form.getInputProps('scopes')}
              />
              <TextInput
                label={t('sso:fields.allowedHostedDomain')}
                description={t('sso:fields.allowedHostedDomainHelp')}
                placeholder="acme.com"
                {...form.getInputProps('allowedHostedDomain')}
              />
            </SimpleGrid>
            <Switch
              label={t('sso:fields.enabled')}
              description={t('sso:fields.enabledHelp')}
              {...form.getInputProps('enabled', { type: 'checkbox' })}
            />
            <Switch
              label={t('sso:fields.global')}
              description={canGlobal ? t('sso:fields.globalHelp') : t('sso:fields.globalDenied')}
              disabled={!canGlobal}
              {...form.getInputProps('global', { type: 'checkbox' })}
            />
            {!form.values.global && (
              <Select
                label={t('sso:fields.tenant')}
                description={t('sso:fields.tenantHelp')}
                searchable
                required
                nothingFoundMessage={t('common:table.noResults')}
                disabled={tenantsQuery.isLoading}
                data={tenantOptions}
                {...form.getInputProps('tenantId')}
              />
            )}
          </Stack>
        </Fieldset>
        {provider && <RedirectUri value={provider.redirectUri} />}
        <Group justify="flex-end">
          <Button variant="default" onClick={onClose}>
            {readOnly ? t('common:actions.close') : t('common:actions.cancel')}
          </Button>
          {!readOnly && (
            <Button type="submit" loading={saving}>
              {t('common:actions.save')}
            </Button>
          )}
        </Group>
      </Stack>
    </form>
  );
}
