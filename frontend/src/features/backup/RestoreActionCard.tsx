import { Alert, Button, Card, Group, List, Stack, Text, ThemeIcon, Title } from '@mantine/core';
import { IconAlertTriangle, IconLock, IconRestore } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';

const RESTORE_STEPS = ['upload', 'validate', 'confirm'] as const;

/** Settings → "Restore backup": explains the irreversible flow and jumps to the restore form below. */
export function RestoreActionCard({
  canImport,
  busy,
  onStart,
}: {
  canImport: boolean;
  busy: boolean;
  onStart: () => void;
}) {
  const { t } = useTranslation('backup');
  return (
    <Card padding="lg" withBorder>
      <Stack gap="md">
        <Group gap="sm" wrap="nowrap">
          <ThemeIcon variant="light" color="red" size="lg" radius="md" aria-hidden>
            <IconRestore size={20} />
          </ThemeIcon>
          <Title order={4}>{t('restoreAction.title')}</Title>
        </Group>
        <Text size="sm" c="dimmed">
          {t('restoreAction.description')}
        </Text>
        <List type="ordered" size="sm" spacing={2}>
          {RESTORE_STEPS.map((step) => (
            <List.Item key={step}>{t(`restoreAction.steps.${step}`)}</List.Item>
          ))}
        </List>
        <Alert color="red" icon={<IconAlertTriangle size={18} />} title={t('restoreAction.irreversibleTitle')}>
          <Text size="sm">{t('restoreAction.irreversible')}</Text>
        </Alert>
        {canImport ? (
          <div>
            <Button color="red" variant="light" leftSection={<IconRestore size={16} />} onClick={onStart} disabled={busy}>
              {t('restoreAction.action')}
            </Button>
          </div>
        ) : (
          <Alert color="gray" icon={<IconLock size={18} />} role="note">
            {t('restoreAction.noPermission')}
          </Alert>
        )}
      </Stack>
    </Card>
  );
}
