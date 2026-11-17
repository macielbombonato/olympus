import { Center, Loader, Stack, Text } from '@mantine/core';
import { useTranslation } from 'react-i18next';

export function FullPageLoader({ label }: { label?: string }) {
  const { t } = useTranslation('common');
  return (
    <Center h="100vh" role="status" aria-live="polite">
      <Stack align="center" gap="xs">
        <Loader type="dots" size="lg" />
        <Text c="dimmed" size="sm">
          {label ?? t('common:loading')}
        </Text>
      </Stack>
    </Center>
  );
}
