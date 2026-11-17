import { Badge } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import type { HealthStatus, Status } from '../api/types';

export function StatusBadge({ status }: { status: Status }) {
  const { t } = useTranslation('common');
  return (
    <Badge color={status === 'ACTIVE' ? 'teal' : 'gray'} variant="light">
      {status === 'ACTIVE' ? t('common:status.active') : t('common:status.locked')}
    </Badge>
  );
}

export function healthColor(status: HealthStatus): string {
  switch (status) {
    case 'UP':
      return 'teal';
    case 'DOWN':
      return 'red';
    case 'UNKNOWN':
      return 'gray';
    default: {
      const exhaustive: never = status;
      return exhaustive;
    }
  }
}

export function HealthBadge({ status }: { status: HealthStatus }) {
  const { t } = useTranslation('common');
  return (
    <Badge color={healthColor(status)} variant="dot">
      {t(`common:health.${status}`)}
    </Badge>
  );
}
