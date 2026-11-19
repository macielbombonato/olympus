import { Box, Group, Stack, Text, UnstyledButton } from '@mantine/core';
import { IconCheck } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { PALETTES, previewSurface, type Palette, type SchemeColors } from './palettes';

function Swatch({ color, label }: { color: string; label: string }) {
  return (
    <Box
      role="img"
      aria-label={label}
      title={label}
      w={22}
      h={22}
      style={{ background: color, borderRadius: 6, border: '1px solid rgba(128,128,128,0.45)' }}
    />
  );
}

function SchemePreview({ scheme, colors }: { scheme: 'light' | 'dark'; colors: SchemeColors }) {
  const { t } = useTranslation('branding');
  const surface = previewSurface(colors.header, scheme);
  return (
    <Group
      gap="xs"
      p={8}
      wrap="nowrap"
      style={{ background: surface, borderRadius: 8, border: '1px solid rgba(128,128,128,0.35)' }}
    >
      <Text size="xs" fw={600} w={44} style={{ color: scheme === 'dark' ? '#e9e9e9' : '#1f1f1f' }}>
        {t(`palette.${scheme}`)}
      </Text>
      <Swatch color={colors.primary} label={`${t(`palette.${scheme}`)} · ${t('palette.primary')} ${colors.primary}`} />
      <Swatch color={colors.accent} label={`${t(`palette.${scheme}`)} · ${t('palette.accent')} ${colors.accent}`} />
      <Text size="xs" style={{ color: scheme === 'dark' ? '#b8b8b8' : '#495057' }} ff="monospace">
        {colors.primary}
      </Text>
    </Group>
  );
}

function PaletteOption({ palette, selected, onSelect }: { palette: Palette; selected: boolean; onSelect: () => void }) {
  const { t } = useTranslation('branding');
  return (
    <UnstyledButton
      type="button"
      role="radio"
      aria-checked={selected}
      onClick={onSelect}
      p="md"
      style={{
        borderRadius: 'var(--mantine-radius-lg)',
        border: `2px solid ${selected ? 'var(--mantine-primary-color-filled)' : 'var(--mantine-color-default-border)'}`,
        background: 'var(--mantine-color-body)',
      }}
    >
      <Stack gap="xs">
        <Group justify="space-between" wrap="nowrap">
          <Text fw={700}>{t(`palette.${palette.id}.name`)}</Text>
          {selected && (
            <Group gap={4} wrap="nowrap" c="var(--mantine-primary-color-filled)">
              <IconCheck size={16} aria-hidden />
              <Text size="xs" fw={600}>
                {t('palette.selected')}
              </Text>
            </Group>
          )}
        </Group>
        <Text size="xs" c="dimmed">
          {t(`palette.${palette.id}.description`)}
        </Text>
        <SchemePreview scheme="light" colors={palette.light} />
        <SchemePreview scheme="dark" colors={palette.dark} />
      </Stack>
    </UnstyledButton>
  );
}

/** Radio group of the available palettes, each previewed in light and dark. */
export function PalettePicker({ value, onChange }: { value: string; onChange: (paletteId: string) => void }) {
  const { t } = useTranslation('branding');
  return (
    <div>
      <Text size="sm" fw={500} id="branding-palette-label">
        {t('palette.label')}
      </Text>
      <Text size="xs" c="dimmed" mb="xs">
        {t('palette.help')}
      </Text>
      <Box
        role="radiogroup"
        aria-labelledby="branding-palette-label"
        style={{ display: 'grid', gap: 'var(--mantine-spacing-md)', gridTemplateColumns: 'repeat(auto-fill, minmax(200px, 1fr))' }}
      >
        {PALETTES.map((p) => (
          <PaletteOption key={p.id} palette={p} selected={value === p.id} onSelect={() => onChange(p.id)} />
        ))}
      </Box>
    </div>
  );
}
