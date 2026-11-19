import {
  ActionIcon,
  Avatar,
  Badge,
  Box,
  Group,
  Menu,
  Text,
  Tooltip,
  UnstyledButton,
  useComputedColorScheme,
  useMantineColorScheme,
} from '@mantine/core';
import { useQuery } from '@tanstack/react-query';
import {
  IconBuildingSkyscraper,
  IconCheck,
  IconChevronDown,
  IconLanguage,
  IconLogout,
  IconMoon,
  IconSun,
  IconUser,
} from '@tabler/icons-react';
import { Link } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { authApi, tenantsApi } from '../api/auth';
import { qk } from '../api/queryClient';
import { P } from '../auth/permissions';
import { useAuth } from '../auth/useAuth';
import { getPalette } from '../branding/palettes';
import { UserAvatar } from '../components/UserAvatar';
import { activeTenants } from '../features/tenants/activeTenants';
import { useSwitchTenant } from '../features/tenants/useSwitchTenant';
import { LANGUAGES, changeLanguage, currentLanguage } from '../i18n';

export function ColorSchemeToggle() {
  const { t } = useTranslation('common');
  const { setColorScheme } = useMantineColorScheme();
  const computed = useComputedColorScheme('light', { getInitialValueInEffect: true });
  const next = computed === 'dark' ? 'light' : 'dark';
  const label = next === 'dark' ? t('common:theme.dark') : t('common:theme.light');
  return (
    <Tooltip label={label}>
      <ActionIcon variant="default" size="lg" onClick={() => setColorScheme(next)} aria-label={label}>
        {computed === 'dark' ? <IconSun size={18} /> : <IconMoon size={18} />}
      </ActionIcon>
    </Tooltip>
  );
}

export function LanguageSwitcher() {
  const { t } = useTranslation('common');
  const { me, setMe } = useAuth();
  const current = currentLanguage();

  const select = async (code: string) => {
    await changeLanguage(code);
    if (me && me.locale !== code) {
      try {
        // Best effort: persist the preference on the user profile.
        setMe(
          await authApi.updateMe({
            name: me.name,
            email: me.email,
            mobile: me.mobile,
            locale: code,
            avatarFileId: me.avatarFileId,
          }),
        );
      } catch {
        /* ignore: the local preference is already saved */
      }
    }
  };

  return (
    <Menu position="bottom-end" withinPortal shadow="md">
      <Menu.Target>
        <Tooltip label={t('common:language.label')}>
          <ActionIcon variant="default" size="lg" aria-label={t('common:language.label')}>
            <IconLanguage size={18} />
          </ActionIcon>
        </Tooltip>
      </Menu.Target>
      <Menu.Dropdown>
        <Menu.Label>{t('common:language.label')}</Menu.Label>
        {LANGUAGES.map((l) => (
          <Menu.Item
            key={l.code}
            onClick={() => void select(l.code)}
            rightSection={l.code === current ? <IconCheck size={14} /> : null}
            lang={l.code}
          >
            {l.label}
          </Menu.Item>
        ))}
      </Menu.Dropdown>
    </Menu>
  );
}

export function TenantSwitcher() {
  const { t } = useTranslation(['tenants', 'common']);
  const { me, hasPermission } = useAuth();
  const canSwitch = hasPermission(P.TENANT_MANAGER);
  const switchTenant = useSwitchTenant();
  const { data: tenants } = useQuery({
    queryKey: qk.tenantsAll,
    queryFn: tenantsApi.all,
    enabled: canSwitch && hasPermission(P.TENANT_LIST),
    select: activeTenants,
  });
  if (!me) return null;

  const badge = (
    <Badge
      size="lg"
      variant="light"
      leftSection={<IconBuildingSkyscraper size={14} />}
      rightSection={canSwitch && tenants ? <IconChevronDown size={12} /> : null}
      style={{ textTransform: 'none', cursor: canSwitch && tenants ? 'pointer' : 'default' }}
    >
      {me.tenant.name}
    </Badge>
  );

  if (!canSwitch || !tenants) {
    return (
      <Tooltip label={t('tenants:switch.current', { key: me.tenant.key })}>
        <span>{badge}</span>
      </Tooltip>
    );
  }

  return (
    <Menu position="bottom-end" withinPortal shadow="md" width={260}>
      <Menu.Target>
        <UnstyledButton aria-label={t('tenants:switch.label')}>{badge}</UnstyledButton>
      </Menu.Target>
      <Menu.Dropdown mah={360} style={{ overflowY: 'auto' }}>
        <Menu.Label>{t('tenants:switch.label')}</Menu.Label>
        {tenants.map((tn) => (
          <Menu.Item
            key={tn.id}
            disabled={tn.status === 'LOCKED' || switchTenant.isPending}
            leftSection={<Avatar size={22} color={getPalette(tn.paletteId).light.primary} radius="sm">{tn.key.slice(0, 2).toUpperCase()}</Avatar>}
            rightSection={tn.id === me.tenant.id ? <IconCheck size={14} /> : null}
            onClick={() => tn.id !== me.tenant.id && switchTenant.mutate(tn.id)}
          >
            <Text size="sm">{tn.name}</Text>
            <Text size="xs" c="dimmed">
              {tn.key}
            </Text>
          </Menu.Item>
        ))}
      </Menu.Dropdown>
    </Menu>
  );
}

export function UserMenu() {
  const { t } = useTranslation('common');
  const { me, logout } = useAuth();
  if (!me) return null;
  return (
    <Menu position="bottom-end" withinPortal shadow="md" width={240}>
      <Menu.Target>
        <UnstyledButton aria-label={t('common:userMenu.open')}>
          <Group gap={8} wrap="nowrap">
            <UserAvatar name={me.name} fileId={me.avatarFileId} radius="xl" size={34} />
            <Box visibleFrom="md" style={{ lineHeight: 1 }}>
              <Text size="sm" fw={600}>
                {me.name}
              </Text>
              <Text size="xs" c="dimmed">
                @{me.username}
              </Text>
            </Box>
            <IconChevronDown size={14} />
          </Group>
        </UnstyledButton>
      </Menu.Target>
      <Menu.Dropdown>
        <Menu.Label>
          {me.email}
          {me.root && (
            <Badge ml={6} size="xs" color="grape" variant="light">
              root
            </Badge>
          )}
        </Menu.Label>
        <Menu.Item component={Link} to="/profile" leftSection={<IconUser size={16} />}>
          {t('common:userMenu.profile')}
        </Menu.Item>
        <Menu.Divider />
        <Menu.Item color="red" leftSection={<IconLogout size={16} />} onClick={() => void logout()}>
          {t('common:userMenu.logout')}
        </Menu.Item>
      </Menu.Dropdown>
    </Menu>
  );
}
