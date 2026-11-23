import { useState } from 'react';
import { Button, Modal, Stack, Text } from '@mantine/core';
import { useNavigate } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { useAuth } from '../../auth/useAuth';

/** Restore invalidates every session, so the only way forward is signing in again with the restored credentials. */
export function PostRestoreModal({ opened }: { opened: boolean }) {
  const { t } = useTranslation('backup');
  const { logout } = useAuth();
  const navigate = useNavigate();
  const [pending, setPending] = useState(false);

  const goToLogin = async () => {
    setPending(true);
    try {
      await logout();
    } catch {
      /* the old token is invalid anyway; the local session is dropped below by navigating to login */
    }
    navigate('/login', { replace: true });
  };

  return (
    <Modal
      opened={opened}
      onClose={() => undefined}
      withCloseButton={false}
      closeOnEscape={false}
      closeOnClickOutside={false}
      title={t('postRestore.title')}
    >
      <Stack gap="md">
        <Text size="sm">{t('postRestore.message')}</Text>
        <Text size="sm" c="dimmed">
          {t('postRestore.hint')}
        </Text>
        <Button onClick={() => void goToLogin()} loading={pending} data-autofocus>
          {t('postRestore.login')}
        </Button>
      </Stack>
    </Modal>
  );
}
