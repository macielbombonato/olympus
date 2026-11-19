import { Group, Text, ThemeIcon } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import { useAppBranding } from '../branding/appBranding';
import { getAppIcon } from '../branding/icons';

export function Logo({ withTagline = true, size = 'md' }: { withTagline?: boolean; size?: 'md' | 'lg' }) {
  const { t } = useTranslation('common');
  const { appName, iconId } = useAppBranding();
  const Mark = getAppIcon(iconId).Icon;
  const big = size === 'lg';
  return (
    <Group gap={10} wrap="nowrap">
      <ThemeIcon
        size={big ? 44 : 34}
        radius="md"
        variant="gradient"
        gradient={{ from: 'var(--mantine-primary-color-7)', to: 'var(--mantine-color-accent-7)', deg: 135 }}
        aria-hidden
      >
        <Mark size={big ? 26 : 20} />
      </ThemeIcon>
      <div style={{ lineHeight: 1.1 }}>
        <Text fw={800} lineClamp={1} maw={220} fz={big ? 26 : 19} style={{ letterSpacing: '-0.02em' }}>
          {appName}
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
