import { useState } from 'react';
import { Button, Group, Modal, PasswordInput, Stack, Text } from '@mantine/core';
import { useForm } from '@mantine/form';
import { useTranslation } from 'react-i18next';
import { usersApi } from '../../api/auth';
import type { User } from '../../api/types';
import { MIN_PASSWORD_LENGTH, PasswordStrength } from '../../components/PasswordStrength';
import { notifyError, notifySuccess } from '../../lib/notify';

export function SetPasswordModal({ user, opened, onClose }: { user: User; opened: boolean; onClose: () => void }) {
  const { t } = useTranslation(['users', 'common']);
  const [loading, setLoading] = useState(false);
  const form = useForm({
    initialValues: { password: '', confirm: '' },
    validate: {
      password: (v) => (v.length >= MIN_PASSWORD_LENGTH ? null : t('common:password.tooShort', { min: MIN_PASSWORD_LENGTH })),
      confirm: (v, values) => (v === values.password ? null : t('common:password.mismatch')),
    },
  });

  const close = () => {
    form.reset();
    onClose();
  };

  const submit = form.onSubmit(async ({ password }) => {
    setLoading(true);
    try {
      await usersApi.setPassword(user.id, password);
      notifySuccess(t('users:toast.passwordSet', { name: user.name }));
      close();
    } catch (e) {
      notifyError(e);
    } finally {
      setLoading(false);
    }
  });

  return (
    <Modal opened={opened} onClose={close} title={t('users:setPassword.title')}>
      <form onSubmit={submit} noValidate>
        <Stack>
          <Text size="sm" c="dimmed">
            {t('users:setPassword.description', { name: user.name })}
          </Text>
          <div>
            <PasswordInput
              label={t('users:setPassword.new')}
              autoComplete="new-password"
              data-autofocus
              required
              {...form.getInputProps('password')}
            />
            <PasswordStrength value={form.values.password} />
          </div>
          <PasswordInput
            label={t('users:setPassword.confirm')}
            autoComplete="new-password"
            required
            {...form.getInputProps('confirm')}
          />
          <Group justify="flex-end">
            <Button variant="default" onClick={close}>
              {t('common:actions.cancel')}
            </Button>
            <Button type="submit" loading={loading}>
              {t('users:setPassword.submit')}
            </Button>
          </Group>
        </Stack>
      </form>
    </Modal>
  );
}
