import { Group, Text, ThemeIcon } from '@mantine/core';
import { IconBuildingBank } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';

export function Logo({ withTagline = true, size = 'md' }: { withTagline?: boolean; size?: 'md' | 'lg' }) {
  const { t } = useTranslation('common');
  const big = size === 'lg';
  return (
    <Group gap={10} wrap="nowrap">
      <ThemeIcon
        size={big ? 44 : 34}
        radius="md"
        variant="gradient"
        gradient={{ from: 'var(--mantine-primary-color-filled)', to: 'grape', deg: 135 }}
        aria-hidden
      >
        <IconBuildingBank size={big ? 26 : 20} />
      </ThemeIcon>
      <div style={{ lineHeight: 1.1 }}>
        <Text fw={800} fz={big ? 26 : 19} style={{ letterSpacing: '-0.02em' }}>
          Olympus
        </Text>
        {withTagline && (
          <Text fz={11} c="dimmed" visibleFrom="xs">
            {t('common:app.tagline')}
          </Text>
        )}
      </div>
    </Group>
  );
}
