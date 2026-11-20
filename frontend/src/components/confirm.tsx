import type { ReactNode } from 'react';
import { Text } from '@mantine/core';
import { modals } from '@mantine/modals';
import i18n from '../i18n';

/** Opens a confirmation modal; resolves `onConfirm` only after the user explicitly confirms. */
export function confirmAction({
  title,
  message,
  confirmLabel,
  danger = false,
  onConfirm,
}: {
  title: string;
  message: ReactNode;
  confirmLabel?: string;
  danger?: boolean;
  onConfirm: () => void | Promise<unknown>;
}) {
  modals.openConfirmModal({
    title,
    children: typeof message === 'string' ? <Text size="sm">{message}</Text> : message,
    labels: {
      confirm: confirmLabel ?? i18n.t('common:actions.confirm'),
      cancel: i18n.t('common:actions.cancel'),
    },
    confirmProps: { color: danger ? 'red' : undefined, 'data-autofocus': true },
    onConfirm: () => {
      // mutateAsync rejects after the caller's onError already reported it. Catch here so that
      // rejection is not an unhandled promise rejection.
      void Promise.resolve(onConfirm()).catch(() => undefined);
    },
  });
}
