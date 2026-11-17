import { useState } from 'react';
import { Alert, Anchor, Button, Center, Stack, TextInput } from '@mantine/core';
import { isEmail, useForm } from '@mantine/form';
import { IconArrowLeft, IconAt, IconMailCheck } from '@tabler/icons-react';
import { Link } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { authApi } from '../../api/auth';
import { notifyError } from '../../lib/notify';
import { AuthLayout } from './AuthLayout';

export function ForgotPasswordPage() {
  const { t } = useTranslation(['auth', 'common']);
  const [sent, setSent] = useState(false);
  const [loading, setLoading] = useState(false);
  const form = useForm({
    initialValues: { email: '' },
    validate: { email: isEmail(t('auth:forgot.emailInvalid')) },
  });

  const submit = form.onSubmit(async ({ email }) => {
    setLoading(true);
    try {
      await authApi.forgotPassword(email.trim());
      setSent(true);
    } catch (e) {
      notifyError(e);
    } finally {
      setLoading(false);
    }
  });

  return (
    <AuthLayout title={t('auth:forgot.title')} subtitle={t('auth:forgot.subtitle')}>
      {sent ? (
        <Stack>
          <Alert color="teal" icon={<IconMailCheck size={18} />} title={t('auth:forgot.sentTitle')} role="status">
            {t('auth:forgot.sentMessage')}
          </Alert>
          <Button component={Link} to="/login" variant="light" leftSection={<IconArrowLeft size={16} />}>
            {t('auth:common.backToLogin')}
          </Button>
        </Stack>
      ) : (
        <form onSubmit={submit} noValidate>
          <Stack>
            <TextInput
              label={t('auth:forgot.email')}
              placeholder="you@company.com"
              leftSection={<IconAt size={16} />}
              type="email"
              autoComplete="email"
              autoFocus
              required
              {...form.getInputProps('email')}
            />
            <Button type="submit" fullWidth loading={loading}>
              {t('auth:forgot.submit')}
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
