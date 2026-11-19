import type { ReactNode } from 'react';
import { Box, Group, Paper, SimpleGrid, Stack, Text, ThemeIcon, Title } from '@mantine/core';
import { IconApps, IconLanguage, IconShieldCheck, IconUsersGroup } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { useBrandedTitle, useAppBranding } from '../../branding/appBranding';
import { getAppIcon } from '../../branding/icons';
import { Logo } from '../../components/Logo';
import { ColorSchemeToggle, LanguageSwitcher } from '../../layout/HeaderControls';

function Illustration() {
  return (
    <svg viewBox="0 0 400 260" width="100%" role="img" aria-hidden style={{ maxWidth: 420 }}>
      <defs>
        <linearGradient id="col" x1="0" x2="0" y1="0" y2="1">
          <stop offset="0" stopColor="#fff" stopOpacity="0.95" />
          <stop offset="1" stopColor="#fff" stopOpacity="0.55" />
        </linearGradient>
      </defs>
      <polygon points="200,20 370,90 30,90" fill="url(#col)" />
      {[60, 115, 170, 225, 280, 335].map((x) => (
        <rect key={x} x={x - 12} y={100} width={24} height={120} rx={4} fill="url(#col)" />
      ))}
      <rect x="30" y="224" width="340" height="16" rx="4" fill="#fff" fillOpacity="0.9" />
      <circle cx="320" cy="40" r="14" fill="#fff" fillOpacity="0.5" />
      <circle cx="60" cy="36" r="6" fill="#fff" fillOpacity="0.4" />
    </svg>
  );
}

export function AuthLayout({ title, subtitle, children }: { title: string; subtitle?: string; children: ReactNode }) {
  const { t } = useTranslation(['auth', 'common']);
  const { appName, iconId } = useAppBranding();
  const Mark = getAppIcon(iconId).Icon;
  useBrandedTitle(title);

  const features = [
    { icon: IconShieldCheck, text: t('auth:layout.featureSecurity') },
    { icon: IconUsersGroup, text: t('auth:layout.featureTenants') },
    { icon: IconApps, text: t('auth:layout.featureModules') },
    { icon: IconLanguage, text: t('auth:layout.featureI18n') },
  ];

  return (
    <SimpleGrid cols={{ base: 1, md: 2 }} spacing={0} className="olympus-auth-bg">
      <Box
        visibleFrom="md"
        p={48}
        style={{
          background:
            'linear-gradient(140deg, var(--mantine-primary-color-7) 0%, var(--mantine-color-accent-8) 100%)',
          color: 'white',
        }}
      >
        <Stack justify="space-between" h="100%">
          <Group gap="xs" wrap="nowrap">
            <Mark size={26} color="#fff" stroke={1.75} aria-hidden />
            <Text fw={800} fz={22} lineClamp={1}>
              {appName}
            </Text>
          </Group>
          <Stack gap="lg" align="flex-start">
            <Illustration />
            <Title order={1} fz={34} lh={1.15} maw={460}>
              {t('auth:layout.headline')}
            </Title>
            <Text fz="lg" opacity={0.85} maw={460}>
              {t('auth:layout.subheadline')}
            </Text>
            <Stack gap={10}>
              {features.map((f) => (
                <Group key={f.text} gap="sm" wrap="nowrap">
                  <ThemeIcon variant="white" color="dark" radius="xl" size={30} opacity={0.9}>
                    <f.icon size={16} />
                  </ThemeIcon>
                  <Text>{f.text}</Text>
                </Group>
              ))}
            </Stack>
          </Stack>
          <Text size="xs" opacity={0.7}>
            {t('common:app.tagline')}
          </Text>
        </Stack>
      </Box>

      <Stack justify="center" align="center" p="md" mih="100vh" pos="relative">
        <Group pos="absolute" top={16} right={16} gap="xs">
          <LanguageSwitcher />
          <ColorSchemeToggle />
        </Group>
        <Box w="100%" maw={420}>
          <Group justify="center" mb="lg">
            <Logo size="lg" withTagline={false} />
          </Group>
          <Paper withBorder shadow="md" p={{ base: 'lg', sm: 32 }} radius="lg">
            <Title order={2} ta="center" fz={24}>
              {title}
            </Title>
            {subtitle && (
              <Text c="dimmed" size="sm" ta="center" mt={6}>
                {subtitle}
              </Text>
            )}
            <Box mt="lg">{children}</Box>
          </Paper>
        </Box>
      </Stack>
    </SimpleGrid>
  );
}
