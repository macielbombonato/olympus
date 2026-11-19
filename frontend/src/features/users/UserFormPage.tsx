import { useEffect, useMemo, useState } from 'react';
import {
  Alert,
  Button,
  Card,
  Grid,
  Group,
  MultiSelect,
  PasswordInput,
  Select,
  SimpleGrid,
  Skeleton,
  Stack,
  Text,
  TextInput,
  Title,
} from '@mantine/core';
import { isEmail, useForm } from '@mantine/form';
import { useQuery } from '@tanstack/react-query';
import { IconDeviceFloppy, IconForms } from '@tabler/icons-react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { authApi, groupsApi, tenantsApi, usersApi } from '../../api/auth';
import { coreApi } from '../../api/core';
import { getFieldErrors } from '../../api/errors';
import { qk, queryClient } from '../../api/queryClient';
import type { CustomField, User } from '../../api/types';
import { canMoveUsersBetweenTenants, P } from '../../auth/permissions';
import { useAuth } from '../../auth/useAuth';
import { CustomFieldInput, validateCustomFields } from '../../components/CustomFieldInput';
import { PageHeader } from '../../components/PageHeader';
import { PermissionPicker } from '../../components/PermissionPicker';
import { MIN_PASSWORD_LENGTH, PasswordStrength } from '../../components/PasswordStrength';
import { LANGUAGES } from '../../i18n';
import { notifyError, notifySuccess } from '../../lib/notify';

export function UserFormPage() {
  const { id } = useParams();
  const editing = !!id;
  const { data: user, isLoading } = useQuery({
    queryKey: qk.user(id ?? ''),
    queryFn: () => usersApi.get(id!),
    enabled: editing,
  });
  if (editing && (isLoading || !user)) {
    return (
      <Stack>
        <Skeleton height={60} />
        <Skeleton height={320} />
        <Skeleton height={200} />
      </Stack>
    );
  }
  return <UserForm user={user} key={user?.id ?? 'new'} />;
}

function UserForm({ user }: { user?: User }) {
  const { t } = useTranslation(['users', 'common']);
  const navigate = useNavigate();
  const { me, hasPermission, applyTokenResponse, reloadMe, logout } = useAuth();
  const editing = !!user;
  const canMoveTenant = editing && canMoveUsersBetweenTenants(me) && !user.systemUser;
  const [saving, setSaving] = useState(false);

  const groupsQuery = useQuery({ queryKey: qk.groupsAll, queryFn: groupsApi.all });
  const tenantsQuery = useQuery({ queryKey: qk.tenantsAll, queryFn: tenantsApi.all, enabled: canMoveTenant });
  const fieldsQuery = useQuery({ queryKey: qk.customFields, queryFn: coreApi.customFields });
  const valuesQuery = useQuery({
    queryKey: qk.customFieldValues(user?.id ?? ''),
    queryFn: () => coreApi.customFieldValues(user!.id),
    enabled: editing,
  });
  const fields = useMemo<CustomField[]>(
    () => [...(fieldsQuery.data ?? [])].sort((a, b) => a.sortOrder - b.sortOrder || a.label.localeCompare(b.label)),
    [fieldsQuery.data],
  );

  const [custom, setCustom] = useState<Record<string, string | null>>({});
  const [customErrors, setCustomErrors] = useState<Record<string, string>>({});
  useEffect(() => {
    if (!fieldsQuery.data || (editing && !valuesQuery.data)) return;
    const initial: Record<string, string | null> = {};
    fieldsQuery.data.forEach((f) => {
      initial[f.id] = editing ? null : f.defaultValue;
    });
    valuesQuery.data?.forEach((v) => {
      initial[v.fieldId] = v.value;
    });
    setCustom(initial);
  }, [fieldsQuery.data, valuesQuery.data, editing]);

  const form = useForm({
    initialValues: {
      username: user?.username ?? '',
      name: user?.name ?? '',
      email: user?.email ?? '',
      mobile: user?.mobile ?? '',
      password: '',
      locale: user?.locale ?? 'en',
      groupIds: user?.groupIds ?? [],
      permissions: user?.permissions ?? [],
      tenantId: user?.tenantId ?? '',
    },
    validate: {
      username: (v) =>
        editing ? null : /^[a-zA-Z0-9._-]{3,64}$/.test(v.trim()) ? null : t('users:validation.username'),
      name: (v) => (v.trim().length >= 2 ? null : t('users:validation.name')),
      email: isEmail(t('users:validation.email')),
      password: (v) =>
        editing || v.length >= MIN_PASSWORD_LENGTH ? null : t('common:password.tooShort', { min: MIN_PASSWORD_LENGTH }),
    },
  });

  const inherited = useMemo(() => {
    const selected = new Set(form.values.groupIds);
    const set = new Set<string>();
    groupsQuery.data
      ?.filter((g) => selected.has(g.id) && g.status === 'ACTIVE')
      .forEach((g) => g.permissions.forEach((p) => set.add(p)));
    return [...set];
  }, [form.values.groupIds, groupsQuery.data]);

  const tenantOptions = useMemo(
    () =>
      (tenantsQuery.data ?? [])
        .filter((tn) => tn.status === 'ACTIVE' || tn.id === user?.tenantId)
        .map((tn) => ({ value: tn.id, label: `${tn.name} (${tn.key})` })),
    [tenantsQuery.data, user?.tenantId],
  );
  const movingTenant = canMoveTenant && !!user && form.values.tenantId !== '' && form.values.tenantId !== user.tenantId;
  const movingSelf = movingTenant && user?.id === me?.id;

  const selectedRootGroup = groupsQuery.data?.some((g) => g.root && form.values.groupIds.includes(g.id));

  const submit = form.onSubmit(async (values) => {
    const cfErrors = validateCustomFields(fields, custom, t('common:validation.required'));
    setCustomErrors(cfErrors);
    if (Object.keys(cfErrors).length) return;

    setSaving(true);
    try {
      const base = {
        name: values.name.trim(),
        email: values.email.trim(),
        mobile: values.mobile.trim() || null,
        locale: values.locale || null,
        groupIds: values.groupIds,
        permissions: values.permissions,
      };
      const saved = editing
        ? await usersApi.update(user.id, {
            ...base,
            avatarFileId: user.avatarFileId,
            ...(movingTenant ? { tenantId: values.tenantId } : {}),
          })
        : await usersApi.create({ ...base, username: values.username.trim(), password: values.password });

      if (fields.length) {
        try {
          await coreApi.saveCustomFieldValues(
            saved.id,
            fields.map((f) => ({ fieldId: f.id, value: custom[f.id] ?? null })),
          );
        } catch (e) {
          notifyError(e, t('users:toast.customFieldsError'));
        }
      }
      await queryClient.invalidateQueries({ queryKey: ['users'] });
      await queryClient.invalidateQueries({ queryKey: qk.customFieldValues(saved.id) });
      notifySuccess(editing ? t('users:toast.updated', { name: saved.name }) : t('users:toast.created', { name: saved.name }));
      if (movingTenant) {
        notifySuccess(t('users:form.tenantMoved', { name: saved.name, tenant: saved.tenantName }));
      }
      if (movingSelf) {
        // The move revoked our refresh tokens and the access token still names the old tenant: renew the session.
        try {
          applyTokenResponse(await authApi.reissueSession());
          queryClient.removeQueries();
          await reloadMe();
          navigate('/');
        } catch (e) {
          notifyError(e, t('users:form.tenantSessionError'));
          await logout();
        }
        return;
      }
      // A caller who cannot see other tenants' users no longer sees the moved user.
      const stillVisible = !movingTenant || hasPermission(P.USER_VIEW_ALL_DATA);
      navigate(hasPermission(P.USER_VIEW) && stillVisible ? `/users/${saved.id}` : '/users');
    } catch (e) {
      form.setErrors(getFieldErrors(e));
      notifyError(e);
    } finally {
      setSaving(false);
    }
  });

  const title = editing ? t('users:form.editTitle', { name: user.name }) : t('users:form.newTitle');

  return (
    <form onSubmit={submit} noValidate>
      <PageHeader
        title={title}
        breadcrumbs={[
          { label: t('users:list.title'), to: '/users' },
          ...(editing ? [{ label: user.name, to: `/users/${user.id}` }] : []),
          { label: editing ? t('common:actions.edit') : t('users:list.new') },
        ]}
        actions={
          <>
            <Button variant="default" component={Link} to={editing ? `/users/${user.id}` : '/users'}>
              {t('common:actions.cancel')}
            </Button>
            <Button type="submit" loading={saving} leftSection={<IconDeviceFloppy size={16} />}>
              {t('common:actions.save')}
            </Button>
          </>
        }
      />

      <Grid gap="lg">
        <Grid.Col span={{ base: 12, lg: 7 }}>
          <Card padding="lg">
            <Title order={4} mb="md">
              {t('users:form.account')}
            </Title>
            <SimpleGrid cols={{ base: 1, sm: 2 }}>
              <TextInput
                label={t('users:fields.username')}
                description={editing ? t('users:form.usernameImmutable') : undefined}
                disabled={editing}
                required
                autoComplete="off"
                {...form.getInputProps('username')}
              />
              <TextInput label={t('users:fields.name')} required {...form.getInputProps('name')} />
              <TextInput label={t('users:fields.email')} type="email" required {...form.getInputProps('email')} />
              <TextInput label={t('users:fields.mobile')} type="tel" {...form.getInputProps('mobile')} />
              <Select
                label={t('users:fields.locale')}
                data={LANGUAGES.map((l) => ({ value: l.code, label: l.label }))}
                allowDeselect={false}
                {...form.getInputProps('locale')}
              />
              {!editing && (
                <div>
                  <PasswordInput
                    label={t('users:fields.password')}
                    required
                    autoComplete="new-password"
                    {...form.getInputProps('password')}
                  />
                  <PasswordStrength value={form.values.password} />
                </div>
              )}
            </SimpleGrid>
          </Card>
        </Grid.Col>

        <Grid.Col span={{ base: 12, lg: 5 }}>
          <Stack gap="lg">
            {editing && (
              <Card padding="lg">
                <Title order={4} mb="md">
                  {t('users:form.tenantTitle')}
                </Title>
                {canMoveTenant ? (
                  <>
                    <Select
                      label={t('users:form.tenantMove')}
                      description={t('users:form.tenantMoveHint')}
                      searchable
                      allowDeselect={false}
                      nothingFoundMessage={t('common:table.noResults')}
                      disabled={tenantsQuery.isLoading}
                      data={tenantOptions}
                      {...form.getInputProps('tenantId')}
                    />
                    {movingSelf && (
                      <Alert color="yellow" mt="sm">
                        {t('users:form.tenantMoveSelfHint')}
                      </Alert>
                    )}
                  </>
                ) : (
                  <>
                    <Text size="xs" tt="uppercase" fw={700} c="dimmed">
                      {t('users:form.tenantCurrent')}
                    </Text>
                    <Text size="sm" mt={2}>
                      {user.tenantName} ({user.tenantKey})
                    </Text>
                    <Text size="xs" c="dimmed" mt="xs">
                      {user.systemUser ? t('users:form.tenantSystemHint') : t('users:form.tenantReadOnlyHint')}
                    </Text>
                  </>
                )}
              </Card>
            )}

            <Card padding="lg">
              <Title order={4} mb="md">
                {t('users:form.groups')}
              </Title>
              <MultiSelect
                label={t('users:fields.groups')}
                placeholder={t('users:form.groupsPlaceholder')}
                searchable
                clearable
                nothingFoundMessage={t('common:table.noResults')}
                disabled={groupsQuery.isLoading}
                data={(groupsQuery.data ?? []).map((g) => ({
                  value: g.id,
                  label: g.status === 'LOCKED' ? `${g.name} (${t('common:status.locked')})` : g.name,
                }))}
                {...form.getInputProps('groupIds')}
              />
              {selectedRootGroup && (
                <Text size="xs" c="grape" mt="xs">
                  {t('users:form.rootGroupWarning')}
                </Text>
              )}
            </Card>

            <Card padding="lg">
              <Group gap="xs" mb="md">
                <IconForms size={18} />
                <Title order={4}>{t('users:form.customFields')}</Title>
              </Group>
              {fieldsQuery.isLoading || (editing && valuesQuery.isLoading) ? (
                <Stack>
                  <Skeleton height={36} />
                  <Skeleton height={36} />
                </Stack>
              ) : fields.length === 0 ? (
                <Text size="sm" c="dimmed">
                  {t('users:form.noCustomFields')}
                </Text>
              ) : (
                <Stack gap="sm">
                  {fields.map((f) => (
                    <CustomFieldInput
                      key={f.id}
                      field={f}
                      value={custom[f.id] ?? null}
                      error={customErrors[f.id]}
                      onChange={(v) => setCustom((c) => ({ ...c, [f.id]: v }))}
                    />
                  ))}
                </Stack>
              )}
            </Card>
          </Stack>
        </Grid.Col>

        <Grid.Col span={12}>
          <Card padding="lg">
            <Title order={4}>{t('users:form.directPermissions')}</Title>
            <Text size="sm" c="dimmed" mb="md">
              {t('users:form.directPermissionsHint')}
            </Text>
            <PermissionPicker
              value={form.values.permissions}
              onChange={(v) => form.setFieldValue('permissions', v)}
              inherited={inherited}
            />
          </Card>
        </Grid.Col>
      </Grid>
    </form>
  );
}
