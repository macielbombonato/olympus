import { Box, Stack, Text, ThemeIcon, UnstyledButton } from '@mantine/core';
import { IconCheck } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { APP_ICON_IDS, getAppIcon } from './icons';

function IconOption({
  id,
  selected,
  onSelect,
}: {
  id: (typeof APP_ICON_IDS)[number];
  selected: boolean;
  onSelect: () => void;
}) {
  const { t } = useTranslation('branding');
  const { Icon } = getAppIcon(id);
  const label = t(`icon.${id}`);
  return (
    <UnstyledButton
      type="button"
      role="radio"
      aria-checked={selected}
      aria-label={selected ? `${label} (${t('icon.selected')})` : label}
      onClick={onSelect}
      p={8}
      style={{
        borderRadius: 'var(--mantine-radius-md)',
        border: `2px solid ${selected ? 'var(--mantine-primary-color-filled)' : 'var(--mantine-color-default-border)'}`,
        background: selected ? 'var(--mantine-primary-color-light)' : 'transparent',
        textAlign: 'center',
      }}
    >
      <Stack gap={4} align="center">
        <ThemeIcon size={36} radius="md" variant={selected ? 'filled' : 'light'} aria-hidden>
          <Icon size={20} />
        </ThemeIcon>
        <Text size="xs" fw={selected ? 700 : 500} lineClamp={1} component="span">
          {selected && <IconCheck size={12} aria-hidden style={{ marginRight: 4, verticalAlign: -1 }} />}
          {label}
        </Text>
      </Stack>
    </UnstyledButton>
  );
}

/** Clickable grid of app marks. Stores a stable id; the user never types an icon name. */
export function IconPicker({ value, onChange }: { value: string; onChange: (iconId: string) => void }) {
  const { t } = useTranslation('branding');
  return (
    <div>
      <Text size="sm" fw={500} id="branding-icon-label">
        {t('icon.label')}
      </Text>
      <Text size="xs" c="dimmed" mb="xs">
        {t('icon.help')}
      </Text>
      <Box
        role="radiogroup"
        aria-labelledby="branding-icon-label"
        style={{ display: 'grid', gap: 'var(--mantine-spacing-xs)', gridTemplateColumns: 'repeat(auto-fill, minmax(92px, 1fr))' }}
      >
        {APP_ICON_IDS.map((id) => (
          <IconOption key={id} id={id} selected={value === id} onSelect={() => onChange(id)} />
        ))}
      </Box>
    </div>
  );
}
