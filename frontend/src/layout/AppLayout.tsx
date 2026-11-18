import { Suspense } from 'react';
import { Anchor, AppShell, Box, Burger, Center, Group, Loader } from '@mantine/core';
import { useDisclosure, useLocalStorage, useMediaQuery } from '@mantine/hooks';
import { Link, Outlet, useMatch } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { useAuth } from '../auth/useAuth';
import { usePlatformBranding } from '../branding/usePlatformBranding';
import { useAnalytics } from '../components/analytics';
import { Logo } from '../components/Logo';
import { ColorSchemeToggle, LanguageSwitcher, TenantSwitcher, UserMenu } from './HeaderControls';
import { Sidebar } from './Sidebar';

const NAV_WIDTH = 264;
const NAV_WIDTH_COLLAPSED = 72;

export function AppLayout() {
  const { t } = useTranslation('common');
  const { me } = useAuth();
  const { appName } = usePlatformBranding();
  const [mobileOpened, { toggle: toggleMobile, close: closeMobile }] = useDisclosure(false);
  const [collapsed, setCollapsed] = useLocalStorage<boolean>({
    key: 'olympus.sidebar.collapsed',
    defaultValue: false,
    getInitialValueInEffect: false,
  });
  const isMobile = useMediaQuery('(max-width: 48em)');
  const iconOnly = collapsed && !isMobile;
  const isModuleRoute = useMatch('/m/*') != null;
  useAnalytics(me?.tenant.analyticsId);

  return (
    <AppShell
      header={{ height: 60 }}
      navbar={{
        width: iconOnly ? NAV_WIDTH_COLLAPSED : NAV_WIDTH,
        breakpoint: 'sm',
        collapsed: { mobile: !mobileOpened },
      }}
      padding={isModuleRoute ? 0 : 'md'}
      transitionDuration={180}
    >
      <Anchor
        href="#main-content"
        pos="absolute"
        style={{ left: -9999, zIndex: 1000 }}
        onFocus={(e) => (e.currentTarget.style.left = '8px')}
        onBlur={(e) => (e.currentTarget.style.left = '-9999px')}
      >
        {t('common:a11y.skipToContent')}
      </Anchor>
      <AppShell.Header>
        <Group h="100%" px="md" justify="space-between" wrap="nowrap">
          <Group gap="sm" wrap="nowrap">
            <Burger
              opened={mobileOpened}
              onClick={toggleMobile}
              hiddenFrom="sm"
              size="sm"
              aria-label={mobileOpened ? t('common:nav.closeMenu') : t('common:nav.openMenu')}
            />
            <Link to="/" style={{ textDecoration: 'none', color: 'inherit' }} aria-label={appName}>
              <Logo />
            </Link>
          </Group>
          <Group gap="xs" wrap="nowrap">
            <Box visibleFrom="xs">
              <TenantSwitcher />
            </Box>
            <LanguageSwitcher />
            <ColorSchemeToggle />
            <UserMenu />
          </Group>
        </Group>
      </AppShell.Header>
      <AppShell.Navbar>
        <Sidebar
          collapsed={iconOnly}
          onToggleCollapsed={() => setCollapsed((c) => !c)}
          onNavigate={closeMobile}
        />
      </AppShell.Navbar>
      <AppShell.Main id="main-content" tabIndex={-1}>
        <Suspense
          fallback={
            <Center h="50vh">
              <Loader type="dots" />
            </Center>
          }
        >
          {isModuleRoute ? (
            <Outlet />
          ) : (
            <Box maw={1440} mx="auto">
              <Outlet />
            </Box>
          )}
        </Suspense>
      </AppShell.Main>
    </AppShell>
  );
}
