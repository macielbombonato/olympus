import { Box, Button, Card, Group, Stack, Text, TextInput, UnstyledButton } from '@mantine/core';
import { useForm } from '@mantine/form';
import { useMutation } from '@tanstack/react-query';
import { IconCheck, IconDeviceFloppy, IconRestore } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { coreApi } from '../../api/core';
import {
  DEFAULT_APP_NAME,
  DEFAULT_PALETTE_ID,
  MAX_APP_NAME_LENGTH,
  PALETTES,
  previewSurface,
  type Palette,
  type SchemeColors,
} from '../../branding/palettes';
import { setBrandingData, usePlatformBranding } from '../../branding/usePlatformBranding';
import { PageHeader } from '../../components/PageHeader';
import { notifyError, notifySuccess } from '../../lib/notify';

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

export function BrandingPage() {
  const { t } = useTranslation(['branding', 'common']);
  const current = usePlatformBranding();

  const form = useForm<{ appName: string; paletteId: string }>({
    mode: 'controlled',
    initialValues: { appName: current.appName, paletteId: current.paletteId },
    validate: {
      appName: (v) => {
        const name = v.trim();
        if (!name) return t('branding:name.required');
        if (name.length > MAX_APP_NAME_LENGTH) return t('branding:name.tooLong', { max: MAX_APP_NAME_LENGTH });
        return null;
      },
    },
  });

  const save = useMutation({
    mutationFn: (values: { appName: string; paletteId: string }) =>
      coreApi.updateBranding({ appName: values.appName.trim(), paletteId: values.paletteId }),
    onSuccess: (saved) => {
      setBrandingData(saved);
      form.setValues({ appName: saved.appName, paletteId: saved.paletteId });
      form.resetDirty({ appName: saved.appName, paletteId: saved.paletteId });
      notifySuccess(t('branding:toast.saved'));
    },
    onError: (e) => notifyError(e),
  });

  const unchanged =
    form.values.appName.trim() === current.appName && form.values.paletteId === current.paletteId;

  return (
    <>
      <PageHeader
        title={t('branding:title')}
        description={t('branding:description')}
        breadcrumbs={[{ label: t('common:nav.platform') }, { label: t('branding:title') }]}
      />
      <form onSubmit={form.onSubmit((values) => save.mutate(values))} noValidate>
        <Card>
          <Stack gap="lg">
            <TextInput
              label={t('branding:name.label')}
              description={t('branding:name.help', { max: MAX_APP_NAME_LENGTH })}
              placeholder={t('branding:name.placeholder')}
              maxLength={MAX_APP_NAME_LENGTH + 10}
              required
              maw={420}
              {...form.getInputProps('appName')}
            />

            <div>
              <Text size="sm" fw={500} id="branding-palette-label">
                {t('branding:palette.label')}
              </Text>
              <Text size="xs" c="dimmed" mb="xs">
                {t('branding:palette.help')}
              </Text>
              <Box
                role="radiogroup"
                aria-labelledby="branding-palette-label"
                style={{ display: 'grid', gap: 'var(--mantine-spacing-md)', gridTemplateColumns: 'repeat(auto-fill, minmax(240px, 1fr))' }}
              >
                {PALETTES.map((p) => (
                  <PaletteOption
                    key={p.id}
                    palette={p}
                    selected={form.values.paletteId === p.id}
                    onSelect={() => form.setFieldValue('paletteId', p.id)}
                  />
                ))}
              </Box>
              <Text size="xs" c="dimmed" mt="xs">
                {t('branding:preview.tenantNote')}
              </Text>
            </div>

            <Group justify="flex-end">
              <Button
                variant="default"
                leftSection={<IconRestore size={16} />}
                onClick={() =>
                  form.setValues({ appName: DEFAULT_APP_NAME, paletteId: DEFAULT_PALETTE_ID })
                }
              >
                {t('branding:actions.reset')}
              </Button>
              <Button
                type="submit"
                leftSection={<IconDeviceFloppy size={16} />}
                loading={save.isPending}
                disabled={unchanged}
              >
                {t('branding:actions.save')}
              </Button>
            </Group>
          </Stack>
        </Card>
      </form>
    </>
  );
}
