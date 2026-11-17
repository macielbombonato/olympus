import { notifications } from '@mantine/notifications';
import i18n from '../i18n';
import { getErrorMessage } from '../api/errors';

export function notifySuccess(message: string, title?: string) {
  notifications.show({ color: 'teal', title, message, autoClose: 3500 });
}

export function notifyInfo(message: string, title?: string) {
  notifications.show({ color: 'blue', title, message, autoClose: 4000 });
}

export function notifyError(error: unknown, fallback?: string) {
  const message = getErrorMessage(error, fallback ?? i18n.t('common:errors.generic'));
  notifications.show({ color: 'red', title: i18n.t('common:errors.title'), message, autoClose: 6000 });
}
