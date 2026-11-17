import type { ReactNode } from 'react';
import { ActionIcon, AppShell, Divider, Group, NavLink, ScrollArea, Skeleton, Stack, Text, Tooltip } from '@mantine/core';
import { IconLayoutSidebarLeftCollapse, IconLayoutSidebarLeftExpand } from '@tabler/icons-react';
import { NavLink as RouterNavLink, useLocation } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { useAuth } from '../auth/useAuth';
import { menuItemLabel } from '../modules-host/moduleI18n';
import { useUiModules } from '../modules-host/useUiModules';
import { normalizeSubpath } from '../modules-host/bridge';
import { ModuleIcon } from './iconMap';
import { STATIC_NAV } from './navigation';

function NavItem({
  to,
  label,
  icon,
  collapsed,
  end,
  onNavigate,
}: {
  to: string;
  label: string;
  icon: ReactNode;
  collapsed: boolean;
  end?: boolean;
  onNavigate: () => void;
}) {
  const location = useLocation();
  const active = end ? location.pathname === to : location.pathname === to || location.pathname.startsWith(`${to}/`);
  const link = (
    <NavLink
      component={RouterNavLink}
      to={to}
      end={end}
      label={collapsed ? undefined : label}
      aria-label={collapsed ? label : undefined}
      leftSection={icon}
      active={active}
      onClick={onNavigate}
      variant="light"
      style={{ borderRadius: 'var(--mantine-radius-md)' }}
      styles={collapsed ? { root: { justifyContent: 'center' }, section: { marginInlineEnd: 0 } } : undefined}
    />
  );
  return collapsed ? (
    <Tooltip label={label} position="right" withArrow openDelay={100}>
      {link}
    </Tooltip>
  ) : (
    link
  );
}

function SectionTitle({ title, collapsed }: { title: string; collapsed: boolean }) {
  return collapsed ? (
    <Divider my={6} />
  ) : (
    <Text className="olympus-nav-section" px="sm" pt="md" pb={4}>
      {title}
    </Text>
  );
}

export function Sidebar({
  collapsed,
  onToggleCollapsed,
  onNavigate,
}: {
  collapsed: boolean;
  onToggleCollapsed: () => void;
  onNavigate: () => void;
}) {
  const { t } = useTranslation('common');
  const { hasPermission } = useAuth();
  const { data: modules, isLoading } = useUiModules();

  return (
    <>
      <AppShell.Section grow component={ScrollArea} p="xs" type="scroll" aria-label={t('common:a11y.mainNav')}>
        <nav>
          <Stack gap={2}>
            {STATIC_NAV.map((section, i) => {
              const items = section.items.filter((it) => !it.permission || hasPermission(it.permission));
              if (items.length === 0) return null;
              return (
                <Stack gap={2} key={i}>
                  {section.titleKey && <SectionTitle title={t(section.titleKey)} collapsed={collapsed} />}
                  {items.map((it) => (
                    <NavItem
                      key={it.to}
                      to={it.to}
                      end={it.to === '/'}
                      label={t(it.labelKey)}
                      icon={<it.icon size={20} stroke={1.6} />}
                      collapsed={collapsed}
                      onNavigate={onNavigate}
                    />
                  ))}
                </Stack>
              );
            })}

            {isLoading && (
              <Stack gap={6} mt="md" px={collapsed ? 4 : 'sm'}>
                <Skeleton height={10} width="40%" />
                <Skeleton height={28} />
                <Skeleton height={28} />
              </Stack>
            )}
            {modules && modules.length > 0 && (
              <>
                <SectionTitle title={t('common:nav.modulesSection')} collapsed={collapsed} />
                {modules.map((m) => {
                  const items = m.menuItems.length
                    ? m.menuItems
                    : m.uiUrl
                      ? [{ label: m.name, path: '', icon: m.icon }]
                      : [];
                  return items.map((item) => {
                    const sub = normalizeSubpath(item.path);
                    const label = menuItemLabel(m.key, item);
                    const qualified = label === m.name ? label : `${m.name} · ${label}`;
                    return (
                      <NavItem
                        key={`${m.key}:${sub}`}
                        to={`/m/${m.key}${sub ? `/${sub}` : ''}`}
                        label={modules.length > 1 || collapsed ? qualified : label}
                        icon={<ModuleIcon icon={item.icon ?? m.icon} size={20} stroke={1.6} />}
                        collapsed={collapsed}
                        onNavigate={onNavigate}
                      />
                    );
                  });
                })}
              </>
            )}
          </Stack>
        </nav>
      </AppShell.Section>
      <AppShell.Section p="xs" visibleFrom="sm">
        <Group justify={collapsed ? 'center' : 'flex-end'}>
          <Tooltip label={collapsed ? t('common:nav.expand') : t('common:nav.collapse')} position="right">
            <ActionIcon
              variant="subtle"
              color="gray"
              size="lg"
              onClick={onToggleCollapsed}
              aria-label={collapsed ? t('common:nav.expand') : t('common:nav.collapse')}
              aria-expanded={!collapsed}
            >
              {collapsed ? <IconLayoutSidebarLeftExpand size={20} /> : <IconLayoutSidebarLeftCollapse size={20} />}
            </ActionIcon>
          </Tooltip>
        </Group>
      </AppShell.Section>
    </>
  );
}
