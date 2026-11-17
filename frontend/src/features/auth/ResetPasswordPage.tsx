import { useState } from 'react';
import { Alert, Anchor, Button, Center, PasswordInput, Stack } from '@mantine/core';
import { useForm } from '@mantine/form';
import { IconAlertCircle, IconCircleCheck, IconLock } from '@tabler/icons-react';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { authApi } from '../../api/auth';
import { getErrorMessage } from '../../api/errors';
import { MIN_PASSWORD_LENGTH, PasswordStrength } from '../../components/PasswordStrength';
import { notifySuccess } from '../../lib/notify';
import { AuthLayout } from './AuthLayout';

export function ResetPasswordPage() {
  const { t } = useTranslation(['auth', 'common']);
  const [params] = useSearchParams();
  const token = params.get('token') ?? '';
  const navigate = useNavigate();
  const [error, setError] = useState<string | null>(null);
  const [done, setDone] = useState(false);
  const [loading, setLoading] = useState(false);

  const form = useForm({
    initialValues: { password: '', confirm: '' },
    validate: {
      password: (v) => (v.length >= MIN_PASSWORD_LENGTH ? null : t('common:password.tooShort', { min: MIN_PASSWORD_LENGTH })),
      confirm: (v, values) => (v === values.password ? null : t('common:password.mismatch')),
    },
  });

  const submit = form.onSubmit(async ({ password }) => {
    setError(null);
    setLoading(true);
    try {
      await authApi.resetPassword(token, password);
      setDone(true);
      notifySuccess(t('auth:reset.success'));
      window.setTimeout(() => navigate('/login', { replace: true }), 1500);
    } catch (e) {
      setError(getErrorMessage(e, t('auth:reset.invalidToken')));
    } finally {
      setLoading(false);
    }
  });

  return (
    <AuthLayout title={t('auth:reset.title')} subtitle={t('auth:reset.subtitle')}>
      {!token ? (
        <Stack>
          <Alert color="red" icon={<IconAlertCircle size={18} />}>
            {t('auth:reset.missingToken')}
          </Alert>
          <Button component={Link} to="/forgot-password" variant="light">
            {t('auth:reset.requestNew')}
          </Button>
        </Stack>
      ) : done ? (
        <Alert color="teal" icon={<IconCircleCheck size={18} />} role="status">
          {t('auth:reset.success')}
        </Alert>
      ) : (
        <form onSubmit={submit} noValidate>
          <Stack>
            {error && (
              <Alert color="red" icon={<IconAlertCircle size={18} />} role="alert">
                {error}
              </Alert>
            )}
            <div>
              <PasswordInput
                label={t('auth:reset.newPassword')}
                leftSection={<IconLock size={16} />}
                autoComplete="new-password"
                autoFocus
                required
                {...form.getInputProps('password')}
              />
              <PasswordStrength value={form.values.password} />
            </div>
            <PasswordInput
              label={t('auth:reset.confirmPassword')}
              leftSection={<IconLock size={16} />}
              autoComplete="new-password"
              required
              {...form.getInputProps('confirm')}
            />
            <Button type="submit" fullWidth loading={loading}>
              {t('auth:reset.submit')}
            </Button>
            <Center>
              <Anchor component={Link} to="/login" size="sm">
                {t('auth:common.backToLogin')}
              </Anchor>
            </Center>
          </Stack>
        </form>
      )}
    </AuthLayout>
  );
}
