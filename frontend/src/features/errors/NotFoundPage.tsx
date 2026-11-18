import { Button } from '@mantine/core';
import { useBrandedTitle } from '../../branding/usePlatformBranding';
import { IconMapSearch } from '@tabler/icons-react';
import { Link, useNavigate } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { ErrorScreen } from './ErrorScreen';

export function NotFoundPage({ fullHeight = false }: { fullHeight?: boolean }) {
  const { t } = useTranslation(['errors', 'common']);
  const navigate = useNavigate();
  useBrandedTitle('404');
  return (
    <ErrorScreen
      code="404"
      fullHeight={fullHeight}
      icon={<IconMapSearch size={36} />}
      title={t('errors:notFound.title')}
      description={t('errors:notFound.description')}
      actions={
        <>
          <Button variant="default" onClick={() => navigate(-1)}>
            {t('common:actions.goBack')}
          </Button>
          <Button component={Link} to="/">
            {t('common:actions.backToDashboard')}
          </Button>
        </>
      }
    />
  );
}
