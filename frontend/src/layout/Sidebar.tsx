import { useEffect, useMemo, type ReactNode } from 'react';
import {
  ActionIcon,
  AppShell,
  Collapse,
  Divider,
  Group,
  NavLink,
  ScrollArea,
  Skeleton,
  Stack,
  Text,
  Tooltip,
  UnstyledButton,
} from '@mantine/core';
import { useLocalStorage } from '@mantine/hooks';
import { IconChevronDown, IconLayoutSidebarLeftCollapse, IconLayoutSidebarLeftExpand } from '@tabler/icons-react';
import { NavLink as RouterNavLink, useLocation } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { useAuth } from '../auth/useAuth';
import { menuItemLabel } from '../modules-host/moduleI18n';
import { useUiModules } from '../modules-host/useUiModules';
import { ModuleIcon } from './iconMap';
import {
  activeGroupIds,
  buildModuleGroups,
  isGroupOpen,
  isPathActive,
  NAV_GROUPS_STORAGE_KEY,
  openGroups,
  sanitizeGroupsState,
  staticGroupId,
  toggleGroup,
  type NavGroupsState,
} from './navGroups';
import { STATIC_NAV } from './navigation';

function NavItem({
  to,
  label,
  tooltip,
  icon,
  collapsed,
  end,
  onNavigate,
}: {
  to: string;
  label: string;
  tooltip?: string;
  icon: ReactNode;
  collapsed: boolean;
  end?: boolean;
  onNavigate: () => void;
}) {
  const location = useLocation();
  const active = isPathActive(location.pathname, to, end);
  const fullLabel = tooltip ?? label;
  const link = (
    <NavLink
      component={RouterNavLink}
      to={to}
      end={end}
      label={collapsed ? undefined : label}
      aria-label={collapsed ? fullLabel : undefined}
      leftSection={icon}
      active={active}
      onClick={onNavigate}
      variant="light"
      style={{ borderRadius: 'var(--mantine-radius-md)' }}
      styles={collapsed ? { root: { justifyContent: 'center' }, section: { marginInlineEnd: 0 } } : undefined}
    />
  );
  return collapsed ? (
    <Tooltip label={fullLabel} position="right" withArrow openDelay={100}>
      {link}
    </Tooltip>
  ) : (
    link
  );
}

function Chevron({ open }: { open: boolean }) {
  return (
    <IconChevronDown
      size={14}
      stroke={2}
      aria-hidden
      style={{ transition: 'transform 150ms ease', transform: open ? 'none' : 'rotate(-90deg)', flexShrink: 0 }}
    />
  );
}

/** Clickable title of a native section (Administration, Platform…). */
function SectionToggle({
  title,
  open,
  controls,
  onToggle,
}: {
  title: string;
  open: boolean;
  controls: string;
  onToggle: () => void;
}) {
  return (
    <UnstyledButton
      onClick={onToggle}
      aria-expanded={open}
      aria-controls={controls}
      className="olympus-nav-toggle"
      px="sm"
      pt="md"
      pb={4}
    >
      <Group justify="space-between" wrap="nowrap" gap={4}>
        <Text className="olympus-nav-section" component="span">
          {title}
        </Text>
        <Chevron open={open} />
      </Group>
    </UnstyledButton>
  );
}

/** Module block title: a divider line across the menu, labelled with the module icon + name. */
function ModuleToggle({
  name,
  icon,
  open,
  controls,
  onToggle,
}: {
  name: string;
  icon: string | null;
  open: boolean;
  controls: string;
  onToggle: () => void;
}) {
  return (
    <Divider
      mt="md"
      mb={4}
      labelPosition="left"
      label={
        <UnstyledButton
          onClick={onToggle}
          aria-expanded={open}
          aria-controls={controls}
          className="olympus-nav-toggle"
          style={{ width: 'auto' }}
          px={4}
        >
          <Group gap={6} wrap="nowrap">
            <ModuleIcon icon={icon} size={16} stroke={1.6} />
            <Text className="olympus-nav-module" component="span" truncate maw={170}>
              {name}
            </Text>
            <Chevron open={open} />
          </Group>
        </UnstyledButton>
      }
    />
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
  const { t, i18n } = useTranslation('common');
  const { hasPermission, hasAny } = useAuth();
  const { data: modules, isLoading } = useUiModules();
  const { pathname } = useLocation();
  const [groupsState, setGroupsState] = useLocalStorage<NavGroupsState>({
    key: NAV_GROUPS_STORAGE_KEY,
    defaultValue: {},
    getInitialValueInEffect: false,
    deserialize: (raw) => {
      try {
        return sanitizeGroupsState(raw ? JSON.parse(raw) : {});
      } catch {
        return {};
      }
    },
  });

  const sections = useMemo(
    () =>
      STATIC_NAV.map((section) => ({
        ...section,
        groupId: staticGroupId(section.id),
        items: section.items.filter(
          (it) => (!it.permission || hasPermission(it.permission)) && (!it.anyOf || hasAny(it.anyOf)),
        ),
      })).filter((section) => section.items.length > 0),
    [hasPermission, hasAny],
  );

  // i18n.resolvedLanguage: module labels come from i18next bundles and must follow language switches.
  const moduleGroups = useMemo(
    () => buildModuleGroups(modules ?? [], menuItemLabel),
    // eslint-disable-next-line react-hooks/exhaustive-deps -- re-run on language switch
    [modules, i18n.resolvedLanguage],
  );

  // Navigating into a closed group (deep link, module redirect…) opens it; the user can still close it afterwards.
  useEffect(() => {
    const groups = [
      ...sections.map((s) => ({ id: s.groupId, items: s.items.map((it) => ({ to: it.to, end: it.to === '/' })) })),
      ...moduleGroups,
    ];
    const ids = activeGroupIds(groups, pathname);
    if (ids.length) setGroupsState((state) => openGroups(state, ids));
  }, [pathname, sections, moduleGroups, setGroupsState]);

  const toggle = (groupId: string) => setGroupsState((state) => toggleGroup(state, groupId));
  // Icon-only mode has no titles to click, so every group is shown expanded there.
  const shown = (groupId: string) => collapsed || isGroupOpen(groupsState, groupId);

  return (
    <>
      <AppShell.Section grow component={ScrollArea} p="xs" type="scroll" aria-label={t('common:a11y.mainNav')}>
        <nav>
          <Stack gap={2}>
            {sections.map((section) => {
              const open = shown(section.groupId);
              const listId = `nav-${section.groupId.replace(':', '-')}`;
              const items = (
                <Stack gap={2} id={listId}>
                  {section.items.map((it) => (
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
              if (!section.titleKey) return <Stack key={section.id} gap={2}>{items}</Stack>;
              return (
                <Stack key={section.id} gap={2}>
                  {collapsed ? (
                    <Divider my={6} />
                  ) : (
                    <SectionToggle
                      title={t(section.titleKey)}
                      open={open}
                      controls={listId}
                      onToggle={() => toggle(section.groupId)}
                    />
                  )}
                  <Collapse expanded={open}>{items}</Collapse>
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

            {moduleGroups.map((group) => {
              const open = shown(group.id);
              const listId = `nav-${group.id.replace(':', '-')}`;
              return (
                <Stack key={group.id} gap={2} data-module={group.key}>
                  {collapsed ? (
                    <Divider my={6} />
                  ) : (
                    <ModuleToggle
                      name={group.name}
                      icon={group.icon}
                      open={open}
                      controls={listId}
                      onToggle={() => toggle(group.id)}
                    />
                  )}
                  <Collapse expanded={open}>
                    <Stack gap={2} id={listId}>
                      {group.items.map((item) => (
                        <NavItem
                          key={item.to}
                          to={item.to}
                          label={item.label}
                          tooltip={item.label === group.name ? item.label : `${group.name} · ${item.label}`}
                          icon={<ModuleIcon icon={item.icon} size={20} stroke={1.6} />}
                          collapsed={collapsed}
                          onNavigate={onNavigate}
                        />
                      ))}
                    </Stack>
                  </Collapse>
                </Stack>
              );
            })}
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
