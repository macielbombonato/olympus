import { Stack } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import { PageHeader } from '../../components/PageHeader';
import { BackupSection } from '../backup/BackupSection';

/** Administration → Settings. Today it hosts "Backup and restore"; new platform settings get their own section here. */
export function SettingsPage() {
  const { t } = useTranslation('common');
  return (
    <>
      <PageHeader
        title={t('settings.title')}
        description={t('settings.description')}
        breadcrumbs={[{ label: t('nav.administration') }, { label: t('settings.title') }]}
      />
      <Stack gap="xl">
        <BackupSection />
      </Stack>
    </>
  );
}
