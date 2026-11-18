import { Button } from '@mantine/core';
import { useBrandedTitle } from '../../branding/usePlatformBranding';
import { IconLock } from '@tabler/icons-react';
import { Link } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { ErrorScreen } from './ErrorScreen';

export function ForbiddenPage() {
  const { t } = useTranslation(['errors', 'common']);
  useBrandedTitle('403');
  return (
    <ErrorScreen
      code="403"
      icon={<IconLock size={36} />}
      title={t('errors:forbidden.title')}
      description={t('errors:forbidden.description')}
      actions={
        <Button component={Link} to="/">
          {t('common:actions.backToDashboard')}
        </Button>
      }
    />
  );
}
