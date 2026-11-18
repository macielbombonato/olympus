import { useEffect, useState } from 'react';
import {
  Alert,
  Anchor,
  Badge,
  Button,
  Collapse,
  Group,
  Loader,
  PasswordInput,
  Stack,
  Text,
  TextInput,
  UnstyledButton,
} from '@mantine/core';
import { useForm } from '@mantine/form';
import { useDebouncedValue } from '@mantine/hooks';
import { useQuery } from '@tanstack/react-query';
import { IconAlertCircle, IconAt, IconBuildingSkyscraper, IconChevronDown, IconChevronRight, IconLock } from '@tabler/icons-react';
import { Link, useSearchParams } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { authApi } from '../../api/auth';
import { getErrorMessage, getStatus } from '../../api/errors';
import { useAuth } from '../../auth/useAuth';
import { usePlatformBranding } from '../../branding/usePlatformBranding';
import { useBranding } from '../../components/branding';
import { AuthLayout } from './AuthLayout';

export function LoginPage() {
  const { t } = useTranslation(['auth', 'common']);
  const { login } = useAuth();
  const { setLoginTheme } = useBranding();
  const { appName } = usePlatformBranding();
  const [params] = useSearchParams();
  const initialTenant = params.get('tenant') ?? '';
  const [advanced, setAdvanced] = useState(!!initialTenant);
  const [error, setError] = useState<string | null>(null);

  const form = useForm({
    mode: 'controlled',
    initialValues: { username: '', password: '', tenant: initialTenant },
    validate: {
      username: (v) => (v.trim() ? null : t('auth:login.usernameRequired')),
      password: (v) => (v ? null : t('auth:login.passwordRequired')),
    },
  });

  const [tenantKey] = useDebouncedValue(form.values.tenant.trim(), 400);
  const branding = useQuery({
    queryKey: ['public-tenant', tenantKey],
    queryFn: () => authApi.publicTenant(tenantKey),
    enabled: tenantKey.length > 0,
    retry: false,
    staleTime: 5 * 60_000,
  });

  useEffect(() => {
    setLoginTheme(tenantKey && branding.data ? branding.data.theme : null);
  }, [tenantKey, branding.data, setLoginTheme]);
  useEffect(() => () => setLoginTheme(null), [setLoginTheme]);

  const [submitting, setSubmitting] = useState(false);
  const submit = form.onSubmit(async (values) => {
    setError(null);
    setSubmitting(true);
    try {
      await login({
        username: values.username.trim(),
        password: values.password,
        tenant: values.tenant.trim() || undefined,
      });
      // <RedirectIfAuthenticated> sends the user to the page they originally requested.
    } catch (e) {
      const status = getStatus(e);
      setError(
        status === 401
          ? t('auth:login.invalidCredentials')
          : getErrorMessage(e, t('auth:login.genericError')),
      );
      form.setFieldValue('password', '');
    } finally {
      setSubmitting(false);
    }
  });

  return (
    <AuthLayout title={t('auth:login.title')} subtitle={t('auth:login.subtitle', { appName })}>
      <form onSubmit={submit} noValidate>
        <Stack gap="md">
          {error && (
            <Alert color="red" variant="light" icon={<IconAlertCircle size={18} />} role="alert">
              {error}
            </Alert>
          )}
          <TextInput
            label={t('auth:login.username')}
            placeholder={t('auth:login.usernamePlaceholder')}
            leftSection={<IconAt size={16} />}
            autoComplete="username"
            autoFocus
            required
            {...form.getInputProps('username')}
          />
          <PasswordInput
            label={t('auth:login.password')}
            leftSection={<IconLock size={16} />}
            autoComplete="current-password"
            required
            {...form.getInputProps('password')}
          />
          <Group justify="space-between">
            <UnstyledButton
              onClick={() => setAdvanced((o) => !o)}
              aria-expanded={advanced}
              aria-controls="login-advanced"
            >
              <Group gap={4}>
                {advanced ? <IconChevronDown size={14} /> : <IconChevronRight size={14} />}
                <Text size="sm" c="dimmed">
                  {t('auth:login.advanced')}
                </Text>
              </Group>
            </UnstyledButton>
            <Anchor component={Link} to="/forgot-password" size="sm">
              {t('auth:login.forgot')}
            </Anchor>
          </Group>
          <Collapse expanded={advanced} id="login-advanced">
            <TextInput
              label={t('auth:login.tenant')}
              description={t('auth:login.tenantHelp')}
              placeholder="default"
              leftSection={<IconBuildingSkyscraper size={16} />}
              rightSection={branding.isFetching ? <Loader size="xs" /> : null}
              autoComplete="organization"
              {...form.getInputProps('tenant')}
            />
            {tenantKey && branding.data && (
              <Badge mt="xs" variant="light" size="lg" style={{ textTransform: 'none' }}>
                {branding.data.name}
              </Badge>
            )}
            {tenantKey && branding.isError && (
              <Text size="xs" c="red" mt={6}>
                {t('auth:login.tenantNotFound')}
              </Text>
            )}
          </Collapse>
          <Button type="submit" fullWidth size="md" loading={submitting}>
            {t('auth:login.submit')}
          </Button>
        </Stack>
      </form>
    </AuthLayout>
  );
}
