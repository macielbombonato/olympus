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
import { IconAlertCircle, IconAt, IconBuildingSkyscraper, IconChevronDown, IconChevronRight, IconLock } from '@tabler/icons-react';
import { Link, useSearchParams } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { getErrorMessage, getStatus } from '../../api/errors';
import { useAuth } from '../../auth/useAuth';
import { usePublicBranding } from '../../branding/appBranding';
import { useBrandingContext } from '../../branding/BrandingContext';
import { AuthLayout } from './AuthLayout';
import { SsoButtons, useSsoCompletion } from './SsoLogin';

export function LoginPage() {
  const { t } = useTranslation(['auth', 'common']);
  const { login } = useAuth();
  const { branding: current, setLoginPreview } = useBrandingContext();
  const { appName } = current;
  const [params] = useSearchParams();
  const initialTenant = params.get('tenant') ?? '';
  const [advanced, setAdvanced] = useState(!!initialTenant);
  const [error, setError] = useState<string | null>(null);
  const sso = useSsoCompletion();

  const form = useForm({
    mode: 'controlled',
    initialValues: { username: '', password: '', tenant: initialTenant },
    validate: {
      username: (v) => (v.trim() ? null : t('auth:login.usernameRequired')),
      password: (v) => (v ? null : t('auth:login.passwordRequired')),
    },
  });

  const [tenantKey] = useDebouncedValue(form.values.tenant.trim().toLowerCase(), 400);
  const branding = usePublicBranding(tenantKey, tenantKey.length > 0);

  // Typed tenant → its branding; empty or unknown key → the default tenant's branding.
  useEffect(() => {
    setLoginPreview(tenantKey && branding.data ? branding.data : null);
  }, [tenantKey, branding.data, setLoginPreview]);
  useEffect(() => () => setLoginPreview(null), [setLoginPreview]);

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
          {(error ?? sso.error) && (
            <Alert color="red" variant="light" icon={<IconAlertCircle size={18} />} role="alert">
              {error ?? sso.error}
            </Alert>
          )}
          {sso.completing && (
            <Group gap="xs" role="status">
              <Loader size="xs" />
              <Text size="sm">{t('auth:login.ssoCompleting')}</Text>
            </Group>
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
                {branding.data.appName}
              </Badge>
            )}
            {tenantKey && branding.isError && (
              <Text size="xs" c="red" mt={6}>
                {t('auth:login.tenantNotFound')}
              </Text>
            )}
          </Collapse>
          <Button type="submit" fullWidth size="md" loading={submitting} disabled={sso.completing}>
            {t('auth:login.submit')}
          </Button>
          <SsoButtons tenantKey={tenantKey} disabled={submitting || sso.completing} />
        </Stack>
      </form>
    </AuthLayout>
  );
}
