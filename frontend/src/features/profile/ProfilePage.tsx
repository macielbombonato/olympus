import { useEffect, useMemo, useState } from 'react';
import {
  Alert,
  Badge,
  Button,
  Card,
  Code,
  FileButton,
  Grid,
  Group,
  PasswordInput,
  Select,
  SimpleGrid,
  Stack,
  Text,
  TextInput,
  Title,
} from '@mantine/core';
import { isEmail, useForm } from '@mantine/form';
import { useQuery } from '@tanstack/react-query';
import { IconCamera, IconCrown, IconDeviceFloppy, IconKey } from '@tabler/icons-react';
import { useNavigate } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { authApi, tenantsApi } from '../../api/auth';
import { coreApi } from '../../api/core';
import { getFieldErrors, getStatus } from '../../api/errors';
import { qk, queryClient } from '../../api/queryClient';
import type { CustomField } from '../../api/types';
import { canMoveUsersBetweenTenants } from '../../auth/permissions';
import { useMe } from '../../auth/useAuth';
import { CustomFieldInput, validateCustomFields } from '../../components/CustomFieldInput';
import { Detail } from '../../components/Detail';
import { PageHeader } from '../../components/PageHeader';
import { MIN_PASSWORD_LENGTH, PasswordStrength } from '../../components/PasswordStrength';
import { RelativeTime } from '../../components/RelativeTime';
import { UserAvatar } from '../../components/UserAvatar';
import { activeTenants } from '../tenants/activeTenants';
import { tenantOptionLabel } from '../tenants/tenantTree';
import { changeLanguage, isSupportedLanguage, LANGUAGES } from '../../i18n';
import { notifyError, notifySuccess } from '../../lib/notify';

const MAX_AVATAR_BYTES = 5 * 1024 * 1024;

function AvatarCard() {
  const { t } = useTranslation(['profile', 'common']);
  const { me, setMe } = useMe();
  const [uploading, setUploading] = useState(false);

  const upload = async (file: File | null) => {
    if (!file) return;
    if (!file.type.startsWith('image/')) {
      notifyError(new Error(t('profile:avatar.notImage')));
      return;
    }
    if (file.size > MAX_AVATAR_BYTES) {
      notifyError(new Error(t('profile:avatar.tooLarge', { mb: MAX_AVATAR_BYTES / 1024 / 1024 })));
      return;
    }
    setUploading(true);
    try {
      const meta = await coreApi.uploadFile(file, 'user', me.id, true);
      const updated = await authApi.updateMe({
        name: me.name,
        email: me.email,
        mobile: me.mobile,
        locale: me.locale,
        avatarFileId: meta.id,
      });
      setMe(updated);
      notifySuccess(t('profile:avatar.updated'));
    } catch (e) {
      notifyError(e);
    } finally {
      setUploading(false);
    }
  };

  return (
    <Card padding="lg">
      <Stack align="center" gap={6}>
        <UserAvatar name={me.name} fileId={me.avatarFileId} size={112} radius={112} />
        <FileButton onChange={(f) => void upload(f)} accept="image/png,image/jpeg,image/webp,image/gif">
          {(props) => (
            <Button {...props} variant="light" size="xs" leftSection={<IconCamera size={14} />} loading={uploading} mt="xs">
              {t('profile:avatar.change')}
            </Button>
          )}
        </FileButton>
        <Title order={3} ta="center" mt="sm">
          {me.name}
        </Title>
        <Text c="dimmed" size="sm">
          @{me.username}
        </Text>
        <Badge variant="light" style={{ textTransform: 'none' }}>
          {me.tenant.name}
        </Badge>
      </Stack>
      <Stack gap="sm" mt="lg">
        <TenantHome />
        <Detail label={t('profile:stats.signInCount')}>{me.signInCount}</Detail>
        <Detail label={t('profile:stats.lastSignIn')}>
          <RelativeTime value={me.lastSignInAt} size="sm" />
          {me.lastSignInIp && (
            <Text size="xs" c="dimmed">
              IP {me.lastSignInIp}
            </Text>
          )}
        </Detail>
      </Stack>
    </Card>
  );
}

function TenantHome() {
  const { t } = useTranslation(['profile', 'users', 'common']);
  const navigate = useNavigate();
  const { me, applyTokenResponse, reloadMe, logout } = useMe();
  const canMove = canMoveUsersBetweenTenants(me);
  const tenantsQuery = useQuery({
    queryKey: qk.tenantsAll,
    queryFn: tenantsApi.all,
    enabled: canMove,
  });
  const [tenantId, setTenantId] = useState(me.tenant.id);
  const [moving, setMoving] = useState(false);
  useEffect(() => {
    setTenantId(me.tenant.id);
  }, [me.tenant.id]);
  const options = useMemo(
    () => activeTenants(tenantsQuery.data).map((tn) => ({ value: tn.id, label: tenantOptionLabel(tn) })),
    [tenantsQuery.data],
  );
  const changing = canMove && tenantId !== '' && tenantId !== me.tenant.id;

  const move = async () => {
    setMoving(true);
    let moved = false;
    try {
      await authApi.updateMe({
        name: me.name,
        email: me.email,
        mobile: me.mobile,
        locale: me.locale,
        avatarFileId: me.avatarFileId,
        tenantId,
      });
      moved = true;
      const session = await authApi.reissueSession();
      applyTokenResponse(session);
      queryClient.removeQueries();
      await reloadMe();
      notifySuccess(t('users:form.tenantMoved', { name: session.user.name, tenant: session.user.tenant.name }));
      navigate('/');
    } catch (e) {
      if (moved) {
        notifyError(e, t('users:form.tenantSessionError'));
        await logout();
      } else {
        notifyError(e);
      }
    } finally {
      setMoving(false);
    }
  };

  if (!canMove) {
    return (
      <Detail label={t('profile:fields.tenant')}>
        {me.tenant.name} ({me.tenant.key})
      </Detail>
    );
  }

  return (
    <Stack gap="sm">
      <Select
        label={t('users:form.tenantMove')}
        description={t('profile:moveTenantHint')}
        searchable
        allowDeselect={false}
        nothingFoundMessage={t('common:table.noResults')}
        disabled={tenantsQuery.isLoading || moving}
        data={options}
        value={options.some((option) => option.value === tenantId) ? tenantId : null}
        onChange={(value) => {
          if (value) setTenantId(value);
        }}
      />
      {changing && (
        <>
          <Alert color="yellow">{t('profile:moveTenantConfirm')}</Alert>
          <Button loading={moving} onClick={() => void move()}>
            {t('profile:moveTenant')}
          </Button>
        </>
      )}
    </Stack>
  );
}

function ProfileForm() {
  const { t } = useTranslation(['profile', 'common']);
  const { me, setMe } = useMe();
  const [saving, setSaving] = useState(false);
  const fieldsQuery = useQuery({ queryKey: qk.customFields, queryFn: coreApi.customFields });
  const valuesQuery = useQuery({ queryKey: qk.customFieldValues(me.id), queryFn: () => coreApi.customFieldValues(me.id) });
  const fields = useMemo<CustomField[]>(
    () => [...(fieldsQuery.data ?? [])].sort((a, b) => a.sortOrder - b.sortOrder),
    [fieldsQuery.data],
  );
  const [custom, setCustom] = useState<Record<string, string | null>>({});
  const [customErrors, setCustomErrors] = useState<Record<string, string>>({});
  useEffect(() => {
    if (!valuesQuery.data) return;
    setCustom(Object.fromEntries(valuesQuery.data.map((v) => [v.fieldId, v.value])));
  }, [valuesQuery.data]);

  const form = useForm({
    initialValues: { name: me.name, email: me.email, mobile: me.mobile ?? '', locale: me.locale ?? 'en' },
    validate: {
      name: (v) => (v.trim().length >= 2 ? null : t('profile:validation.name')),
      email: isEmail(t('profile:validation.email')),
    },
  });

  const submit = form.onSubmit(async (v) => {
    const cfErrors = validateCustomFields(fields, custom, t('common:validation.required'));
    setCustomErrors(cfErrors);
    if (Object.keys(cfErrors).length) return;
    setSaving(true);
    try {
      const updated = await authApi.updateMe({
        name: v.name.trim(),
        email: v.email.trim(),
        mobile: v.mobile.trim() || null,
        locale: v.locale,
        avatarFileId: me.avatarFileId,
      });
      if (fields.length) {
        await coreApi.saveCustomFieldValues(
          me.id,
          fields.map((f) => ({ fieldId: f.id, value: custom[f.id] ?? null })),
        );
        await queryClient.invalidateQueries({ queryKey: qk.customFieldValues(me.id) });
      }
      setMe(updated);
      if (v.locale && isSupportedLanguage(v.locale)) void changeLanguage(v.locale);
      form.resetDirty();
      notifySuccess(t('profile:toast.saved'));
    } catch (e) {
      form.setErrors(getFieldErrors(e));
      notifyError(e);
    } finally {
      setSaving(false);
    }
  });

  return (
    <Card padding="lg">
      <form onSubmit={submit} noValidate>
        <Title order={4} mb="md">
          {t('profile:form.title')}
        </Title>
        <SimpleGrid cols={{ base: 1, sm: 2 }}>
          <TextInput label={t('profile:fields.name')} required {...form.getInputProps('name')} />
          <TextInput label={t('profile:fields.email')} type="email" required {...form.getInputProps('email')} />
          <TextInput label={t('profile:fields.mobile')} type="tel" {...form.getInputProps('mobile')} />
          <Select
            label={t('profile:fields.locale')}
            data={LANGUAGES.map((l) => ({ value: l.code, label: l.label }))}
            allowDeselect={false}
            {...form.getInputProps('locale')}
          />
          {fields.map((f) => (
            <CustomFieldInput
              key={f.id}
              field={f}
              value={custom[f.id] ?? null}
              error={customErrors[f.id]}
              onChange={(val) => setCustom((c) => ({ ...c, [f.id]: val }))}
            />
          ))}
        </SimpleGrid>
        <Group justify="flex-end" mt="lg">
          <Button type="submit" loading={saving} leftSection={<IconDeviceFloppy size={16} />}>
            {t('common:actions.save')}
          </Button>
        </Group>
      </form>
    </Card>
  );
}

function ChangePasswordCard() {
  const { t } = useTranslation(['profile', 'common']);
  const [saving, setSaving] = useState(false);
  const form = useForm({
    initialValues: { current: '', password: '', confirm: '' },
    validate: {
      current: (v) => (v ? null : t('common:validation.required')),
      password: (v, values) =>
        v.length < MIN_PASSWORD_LENGTH
          ? t('common:password.tooShort', { min: MIN_PASSWORD_LENGTH })
          : v === values.current
            ? t('profile:password.same')
            : null,
      confirm: (v, values) => (v === values.password ? null : t('common:password.mismatch')),
    },
  });

  const submit = form.onSubmit(async (v) => {
    setSaving(true);
    try {
      await authApi.changeMyPassword(v.current, v.password);
      form.reset();
      notifySuccess(t('profile:password.changed'));
    } catch (e) {
      const status = getStatus(e);
      if (status === 400 || status === 401 || status === 403) {
        const fieldErrors = getFieldErrors(e);
        form.setErrors(Object.keys(fieldErrors).length ? fieldErrors : { current: t('profile:password.wrongCurrent') });
      } else {
        notifyError(e);
      }
    } finally {
      setSaving(false);
    }
  });

  return (
    <Card padding="lg">
      <form onSubmit={submit} noValidate>
        <Title order={4} mb="md">
          {t('profile:password.title')}
        </Title>
        <Stack>
          <PasswordInput
            label={t('profile:password.current')}
            autoComplete="current-password"
            required
            {...form.getInputProps('current')}
          />
          <SimpleGrid cols={{ base: 1, sm: 2 }}>
            <div>
              <PasswordInput
                label={t('profile:password.new')}
                autoComplete="new-password"
                required
                {...form.getInputProps('password')}
              />
              <PasswordStrength value={form.values.password} />
            </div>
            <PasswordInput
              label={t('profile:password.confirm')}
              autoComplete="new-password"
              required
              {...form.getInputProps('confirm')}
            />
          </SimpleGrid>
          <Group justify="flex-end">
            <Button type="submit" variant="light" loading={saving} leftSection={<IconKey size={16} />}>
              {t('profile:password.submit')}
            </Button>
          </Group>
        </Stack>
      </form>
    </Card>
  );
}

function AccessCard() {
  const { t } = useTranslation(['profile', 'common']);
  const { me } = useMe();
  return (
    <Card padding="lg">
      <Title order={4} mb="md">
        {t('profile:access.title')}
      </Title>
      <Text size="xs" tt="uppercase" fw={700} c="dimmed" mb={6}>
        {t('profile:access.groups')}
      </Text>
      {me.groups.length ? (
        <Group gap="xs" mb="md">
          {me.groups.map((g) => (
            <Badge key={g.id} variant="light" size="lg" style={{ textTransform: 'none' }}>
              {g.name}
            </Badge>
          ))}
        </Group>
      ) : (
        <Text size="sm" c="dimmed" mb="md">
          {t('profile:access.noGroups')}
        </Text>
      )}
      <Text size="xs" tt="uppercase" fw={700} c="dimmed" mb={6}>
        {t('profile:access.permissions')}
      </Text>
      {me.root ? (
        <Alert color="grape" icon={<IconCrown size={18} />}>
          {t('profile:access.root')}
        </Alert>
      ) : me.permissions.length ? (
        <Group gap={6}>
          {[...me.permissions].sort().map((p) => (
            <Code key={p}>{p}</Code>
          ))}
        </Group>
      ) : (
        <Text size="sm" c="dimmed">
          {t('profile:access.noPermissions')}
        </Text>
      )}
      <Text size="xs" c="dimmed" mt="md">
        {t('common:permissions.effectiveHelp')}
      </Text>
    </Card>
  );
}

export function ProfilePage() {
  const { t } = useTranslation(['profile', 'common']);
  return (
    <>
      <PageHeader title={t('profile:title')} description={t('profile:description')} breadcrumbs={[{ label: t('profile:title') }]} />
      <Grid gap="lg">
        <Grid.Col span={{ base: 12, md: 4 }}>
          <AvatarCard />
        </Grid.Col>
        <Grid.Col span={{ base: 12, md: 8 }}>
          <Stack gap="lg">
            <ProfileForm />
            <ChangePasswordCard />
            <AccessCard />
          </Stack>
        </Grid.Col>
      </Grid>
    </>
  );
}
