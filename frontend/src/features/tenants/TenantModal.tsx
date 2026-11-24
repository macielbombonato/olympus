import { useMemo, useState } from 'react';
import {
  Button,
  Group,
  Modal,
  NumberInput,
  PasswordInput,
  SegmentedControl,
  Select,
  SimpleGrid,
  Stack,
  Switch,
  Tabs,
  Text,
  TextInput,
} from '@mantine/core';
import { isEmail, useForm } from '@mantine/form';
import { useQuery } from '@tanstack/react-query';
import { IconAd2, IconMail, IconPalette, IconSettings } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { tenantsApi } from '../../api/auth';
import { getFieldErrors } from '../../api/errors';
import { qk, queryClient } from '../../api/queryClient';
import type { Status, Tenant, TenantRequest } from '../../api/types';
import { useAuth } from '../../auth/useAuth';
import { IconPicker } from '../../branding/IconPicker';
import { DEFAULT_ICON_ID, isAppIconId } from '../../branding/icons';
import { PalettePicker } from '../../branding/PalettePicker';
import { DEFAULT_APP_NAME, DEFAULT_PALETTE_ID, MAX_APP_NAME_LENGTH } from '../../branding/palettes';
import { notifyError, notifySuccess } from '../../lib/notify';
import { subtreeIds, tenantOptions } from './tenantTree';

type FormValues = Omit<TenantRequest, 'smtpPort'> & { smtpPort: number | string };

export function TenantModal({ tenant, opened, onClose }: { tenant: Tenant | null; opened: boolean; onClose: () => void }) {
  const { t } = useTranslation(['tenants', 'common']);
  return (
    <Modal opened={opened} onClose={onClose} size="lg" title={tenant ? t('tenants:modal.editTitle', { name: tenant.name }) : t('tenants:modal.newTitle')}>
      {opened && <TenantForm key={tenant?.id ?? 'new'} tenant={tenant} onClose={onClose} />}
    </Modal>
  );
}

function TenantForm({ tenant, onClose }: { tenant: Tenant | null; onClose: () => void }) {
  const { t } = useTranslation(['tenants', 'branding', 'common']);
  const { me, reloadMe } = useAuth();
  const [saving, setSaving] = useState(false);
  const [tab, setTab] = useState<string | null>('general');
  const isDefault = tenant?.defaultTenant ?? false;
  const tenantsQuery = useQuery({ queryKey: qk.tenantsAll, queryFn: tenantsApi.all, enabled: !isDefault });
  // UX only: the backend rejects unknown masters and cycles on its own.
  const parentOptions = useMemo(() => {
    const all = tenantsQuery.data ?? [];
    const exclude = tenant ? subtreeIds(all, tenant.id) : new Set<string>();
    const options = tenantOptions(all, exclude);
    if (tenant?.parentTenantId && !options.some((o) => o.value === tenant.parentTenantId)) {
      options.unshift({ value: tenant.parentTenantId, label: tenant.parentTenantName ?? tenant.parentTenantId });
    }
    return options;
  }, [tenantsQuery.data, tenant]);

  const form = useForm<FormValues>({
    initialValues: {
      key: tenant?.key ?? '',
      name: tenant?.name ?? '',
      appName: tenant?.appName ?? DEFAULT_APP_NAME,
      paletteId: tenant?.paletteId ?? DEFAULT_PALETTE_ID,
      iconId: isAppIconId(tenant?.iconId) ? tenant.iconId : DEFAULT_ICON_ID,
      status: tenant?.status ?? 'ACTIVE',
      showAds: tenant?.showAds ?? false,
      adClient: tenant?.adClient ?? '',
      adSlot: tenant?.adSlot ?? '',
      analyticsId: tenant?.analyticsId ?? '',
      sendAuthEmail: tenant?.sendAuthEmail ?? true,
      emailUseTenantConfig: tenant?.emailUseTenantConfig ?? false,
      emailFrom: tenant?.emailFrom ?? '',
      smtpHost: tenant?.smtpHost ?? '',
      smtpPort: tenant?.smtpPort ?? 587,
      smtpUsername: tenant?.smtpUsername ?? '',
      smtpPassword: '',
      smtpTls: tenant?.smtpTls ?? true,
      parentTenantId: tenant?.parentTenantId ?? null,
    },
    validate: {
      key: (v) => (/^[a-z0-9][a-z0-9-]{1,62}$/.test(v) ? null : t('tenants:validation.key')),
      name: (v) => (v.trim().length >= 2 ? null : t('tenants:validation.name')),
      appName: (v) => {
        const name = v.trim();
        if (!name) return t('branding:name.required');
        return name.length > MAX_APP_NAME_LENGTH ? t('branding:name.tooLong', { max: MAX_APP_NAME_LENGTH }) : null;
      },
      emailFrom: (v, values) => (values.emailUseTenantConfig && v ? isEmail(t('tenants:validation.email'))(v) : null),
      smtpHost: (v, values) => (values.emailUseTenantConfig && !v?.trim() ? t('common:validation.required') : null),
      adClient: (v, values) => (values.showAds && !v?.trim() ? t('common:validation.required') : null),
      adSlot: (v, values) => (values.showAds && !v?.trim() ? t('common:validation.required') : null),
    },
  });

  const submit = form.onSubmit(
    async (values) => {
      setSaving(true);
      const blankToNull = (v: string | null | undefined) => (v && v.trim() ? v.trim() : null);
      const body: TenantRequest = {
        ...values,
        name: values.name.trim(),
        appName: values.appName.trim(),
        iconId: values.iconId,
        adClient: blankToNull(values.adClient),
        adSlot: blankToNull(values.adSlot),
        analyticsId: blankToNull(values.analyticsId),
        emailFrom: blankToNull(values.emailFrom),
        smtpHost: blankToNull(values.smtpHost),
        smtpUsername: blankToNull(values.smtpUsername),
        smtpPort: values.smtpPort === '' ? null : Number(values.smtpPort),
        parentTenantId: values.parentTenantId || null,
        // write-only: omit when blank so the stored password is kept
        smtpPassword: values.smtpPassword ? values.smtpPassword : undefined,
      };
      try {
        const saved = tenant ? await tenantsApi.update(tenant.id, body) : await tenantsApi.create(body);
        await queryClient.invalidateQueries({ queryKey: ['tenants'] });
        if (saved.id === me?.tenant.id) await reloadMe(); // branding/ads/analytics of the current tenant
        notifySuccess(tenant ? t('tenants:toast.updated', { name: saved.name }) : t('tenants:toast.created', { name: saved.name }));
        onClose();
      } catch (e) {
        form.setErrors(getFieldErrors(e));
        notifyError(e);
      } finally {
        setSaving(false);
      }
    },
    (errors) => {
      const first = Object.keys(errors)[0];
      if (['key', 'name', 'parentTenantId'].includes(first)) setTab('general');
      else if (['appName', 'paletteId', 'iconId'].includes(first)) setTab('branding');
      else if (first?.startsWith('smtp') || first === 'emailFrom') setTab('email');
      else if (first) setTab('ads');
    },
  );

  const tenantEmail = form.values.emailUseTenantConfig;

  return (
    <form onSubmit={submit} noValidate>
      <Tabs value={tab} onChange={setTab}>
        <Tabs.List mb="md">
          <Tabs.Tab value="general" leftSection={<IconSettings size={16} />}>
            {t('tenants:tabs.general')}
          </Tabs.Tab>
          <Tabs.Tab value="branding" leftSection={<IconPalette size={16} />}>
            {t('tenants:tabs.branding')}
          </Tabs.Tab>
          <Tabs.Tab value="email" leftSection={<IconMail size={16} />}>
            {t('tenants:tabs.email')}
          </Tabs.Tab>
          <Tabs.Tab value="ads" leftSection={<IconAd2 size={16} />}>
            {t('tenants:tabs.ads')}
          </Tabs.Tab>
        </Tabs.List>

        <Tabs.Panel value="general">
          <Stack>
            <SimpleGrid cols={{ base: 1, sm: 2 }}>
              <TextInput
                label={t('tenants:fields.key')}
                description={tenant ? t('tenants:fields.keyImmutable') : t('tenants:fields.keyHelp')}
                disabled={!!tenant}
                required
                data-autofocus
                {...form.getInputProps('key')}
                onChange={(e) => form.setFieldValue('key', e.currentTarget.value.toLowerCase())}
              />
              <TextInput label={t('tenants:fields.name')} required {...form.getInputProps('name')} />
            </SimpleGrid>
            <Select
              label={t('tenants:fields.parent')}
              description={isDefault ? t('tenants:fields.parentDefault') : t('tenants:fields.parentHelp')}
              placeholder={t('tenants:fields.parentNone')}
              searchable
              clearable
              nothingFoundMessage={t('common:table.noResults')}
              disabled={isDefault || tenantsQuery.isLoading}
              data={parentOptions}
              {...form.getInputProps('parentTenantId')}
            />
            <div>
              <Text size="sm" fw={500} mb={6}>
                {t('tenants:fields.status')}
              </Text>
              <SegmentedControl
                value={form.values.status}
                onChange={(v) => form.setFieldValue('status', v as Status)}
                data={[
                  { value: 'ACTIVE', label: t('common:status.active') },
                  { value: 'LOCKED', label: t('common:status.locked') },
                ]}
              />
            </div>
          </Stack>
        </Tabs.Panel>

        <Tabs.Panel value="branding">
          <Stack>
            <Text size="sm" c="dimmed">
              {t('tenants:branding.help')}
            </Text>
            <TextInput
              label={t('branding:name.label')}
              description={t('branding:name.help', { max: MAX_APP_NAME_LENGTH })}
              placeholder={t('branding:name.placeholder')}
              maxLength={MAX_APP_NAME_LENGTH + 10}
              required
              maw={420}
              {...form.getInputProps('appName')}
            />
            <IconPicker value={form.values.iconId} onChange={(v) => form.setFieldValue('iconId', v)} />
            <PalettePicker value={form.values.paletteId} onChange={(v) => form.setFieldValue('paletteId', v)} />
          </Stack>
        </Tabs.Panel>

        <Tabs.Panel value="email">
          <Stack>
            <Switch
              label={t('tenants:fields.sendAuthEmail')}
              description={t('tenants:fields.sendAuthEmailHelp')}
              {...form.getInputProps('sendAuthEmail', { type: 'checkbox' })}
            />
            <Switch
              label={t('tenants:fields.emailUseTenantConfig')}
              description={t('tenants:fields.emailUseTenantConfigHelp')}
              {...form.getInputProps('emailUseTenantConfig', { type: 'checkbox' })}
            />
            <TextInput
              label={t('tenants:fields.emailFrom')}
              placeholder="no-reply@company.com"
              disabled={!tenantEmail}
              {...form.getInputProps('emailFrom')}
            />
            <SimpleGrid cols={{ base: 1, sm: 3 }}>
              <TextInput
                label={t('tenants:fields.smtpHost')}
                placeholder="smtp.company.com"
                disabled={!tenantEmail}
                required={tenantEmail}
                style={{ gridColumn: 'span 2' }}
                {...form.getInputProps('smtpHost')}
              />
              <NumberInput
                label={t('tenants:fields.smtpPort')}
                min={1}
                max={65535}
                allowDecimal={false}
                disabled={!tenantEmail}
                {...form.getInputProps('smtpPort')}
              />
            </SimpleGrid>
            <SimpleGrid cols={{ base: 1, sm: 2 }}>
              <TextInput
                label={t('tenants:fields.smtpUsername')}
                autoComplete="off"
                disabled={!tenantEmail}
                {...form.getInputProps('smtpUsername')}
              />
              <PasswordInput
                label={t('tenants:fields.smtpPassword')}
                description={tenant?.smtpPasswordSet ? t('tenants:fields.smtpPasswordKeep') : undefined}
                placeholder={tenant?.smtpPasswordSet ? t('tenants:fields.smtpPasswordSet') : undefined}
                autoComplete="new-password"
                disabled={!tenantEmail}
                {...form.getInputProps('smtpPassword')}
              />
            </SimpleGrid>
            <Switch label={t('tenants:fields.smtpTls')} disabled={!tenantEmail} {...form.getInputProps('smtpTls', { type: 'checkbox' })} />
          </Stack>
        </Tabs.Panel>

        <Tabs.Panel value="ads">
          <Stack>
            <TextInput
              label={t('tenants:fields.analyticsId')}
              description={t('tenants:fields.analyticsIdHelp')}
              placeholder="G-XXXXXXXXXX"
              {...form.getInputProps('analyticsId')}
            />
            <Switch label={t('tenants:fields.showAds')} {...form.getInputProps('showAds', { type: 'checkbox' })} />
            <SimpleGrid cols={{ base: 1, sm: 2 }}>
              <TextInput
                label={t('tenants:fields.adClient')}
                placeholder="ca-pub-0000000000000000"
                disabled={!form.values.showAds}
                {...form.getInputProps('adClient')}
              />
              <TextInput
                label={t('tenants:fields.adSlot')}
                placeholder="1234567890"
                disabled={!form.values.showAds}
                {...form.getInputProps('adSlot')}
              />
            </SimpleGrid>
          </Stack>
        </Tabs.Panel>
      </Tabs>

      <Group justify="flex-end" mt="xl">
        <Button variant="default" onClick={onClose}>
          {t('common:actions.cancel')}
        </Button>
        <Button type="submit" loading={saving}>
          {t('common:actions.save')}
        </Button>
      </Group>
    </form>
  );
}
