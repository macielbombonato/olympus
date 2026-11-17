import { Badge } from '@mantine/core';
import { IconCrown } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';

export function RootBadge() {
  const { t } = useTranslation('groups');
  return (
    <Badge color="grape" variant="light" size="sm" leftSection={<IconCrown size={12} />}>
      {t('groups:root.badge')}
    </Badge>
  );
}
