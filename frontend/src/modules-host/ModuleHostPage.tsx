import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  ActionIcon,
  Alert,
  Box,
  Button,
  Center,
  Group,
  Loader,
  LoadingOverlay,
  Stack,
  Text,
  Tooltip,
  useComputedColorScheme,
} from '@mantine/core';
import { useBrandedTitle } from '../branding/usePlatformBranding';
import { notifications } from '@mantine/notifications';
import { IconAlertTriangle, IconPlugConnected, IconPlugConnectedX, IconRefresh } from '@tabler/icons-react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { getFreshAccessToken } from '../api/client';
import type { UiModule } from '../api/types';
import { tokenStore } from '../auth/tokenStore';
import { useAuth } from '../auth/useAuth';
import { Empty } from '../components/Empty';
import { ModuleIcon } from '../layout/iconMap';
import {
  buildIframeSrc,
  isModuleDownStatus,
  isTrustedSource,
  moduleApiBase,
  normalizeSubpath,
  parseModuleMessage,
  resolveModuleOrigin,
  resolveNavigateTarget,
  type ContextMessage,
} from './bridge';
import { menuItemLabel } from './moduleI18n';
import { useUiModules } from './useUiModules';

const READY_TIMEOUT_MS = 15_000;
const TOOLBAR_HEIGHT = 44;

export function ModuleHostPage() {
  const { t } = useTranslation(['modules', 'common']);
  const { moduleKey = '', '*': splat = '' } = useParams();
  const { data: modules, isLoading, isError, refetch } = useUiModules();
  const module = modules?.find((m) => m.key === moduleKey);

  if (isLoading) {
    return (
      <Center h="60vh">
        <Loader type="dots" />
      </Center>
    );
  }
  if (isError) {
    return (
      <Box p="xl">
        <Empty
          icon={<IconAlertTriangle size={28} />}
          title={t('modules:host.loadErrorTitle')}
          description={t('modules:host.loadErrorDescription')}
          action={<Button onClick={() => void refetch()}>{t('common:actions.retry')}</Button>}
        />
      </Box>
    );
  }
  if (!module || !module.uiUrl) {
    return (
      <Box p="xl">
        <Empty
          icon={<IconPlugConnected size={28} />}
          title={module ? t('modules:host.noUiTitle') : t('modules:host.unavailableTitle')}
          description={module ? t('modules:host.noUiDescription') : t('modules:host.unavailableDescription', { key: moduleKey })}
          action={
            <Button component={Link} to="/" variant="light">
              {t('common:actions.backToDashboard')}
            </Button>
          }
        />
      </Box>
    );
  }
  return <ModuleFrame key={module.key} module={module} uiUrl={module.uiUrl} subpath={normalizeSubpath(splat)} />;
}

function ModuleFrame({ module, uiUrl, subpath }: { module: UiModule; uiUrl: string; subpath: string }) {
  const { t, i18n } = useTranslation(['modules', 'common']);
  const { me } = useAuth();
  const navigate = useNavigate();
  const colorScheme = useComputedColorScheme('light');
  const frameRef = useRef<HTMLIFrameElement>(null);
  const [ready, setReady] = useState(false);
  const [timedOut, setTimedOut] = useState(false);
  const [offline, setOffline] = useState(false);
  const [reloadKey, setReloadKey] = useState(0);

  const origin = useMemo(() => resolveModuleOrigin(uiUrl, window.location.href), [uiUrl]);
  const src = buildIframeSrc(uiUrl, subpath);
  const activeItem = module.menuItems.find((mi) => normalizeSubpath(mi.path) === subpath.split('/')[0]);
  useBrandedTitle(activeItem ? menuItemLabel(module.key, activeItem) : module.name);

  // Latest values for the (stable) message handler.
  const latest = useRef({ me, subpath, colorScheme, lang: i18n.resolvedLanguage ?? i18n.language });
  latest.current = { me, subpath, colorScheme, lang: i18n.resolvedLanguage ?? i18n.language };

  const sendContext = useCallback(async () => {
    const win = frameRef.current?.contentWindow;
    const { me: user, subpath: path, colorScheme: scheme, lang } = latest.current;
    if (!win || !user) return;
    let token: string | null = null;
    try {
      token = await getFreshAccessToken();
    } catch {
      return; // session expiry is handled globally (logout + toast)
    }
    if (!token) return;
    const message: ContextMessage = {
      type: 'olympus:context',
      token,
      user,
      locale: lang,
      colorScheme: scheme,
      apiBase: moduleApiBase(module.routePrefix),
      path,
    };
    win.postMessage(message, origin);
  }, [module.routePrefix, origin]);

  useEffect(() => {
    const onMessage = (event: MessageEvent) => {
      if (!isTrustedSource(event, frameRef.current?.contentWindow, origin)) return;
      const msg = parseModuleMessage(event.data);
      if (!msg) return;
      switch (msg.type) {
        case 'olympus:ready':
          setReady(true);
          setTimedOut(false);
          void sendContext();
          break;
        case 'olympus:token-request':
          void sendContext();
          break;
        case 'olympus:navigate': {
          const target = resolveNavigateTarget(module.key, msg.path, msg.scope);
          if (target) navigate(target);
          break;
        }
        case 'olympus:notify':
          notifications.show({
            color: msg.level === 'error' ? 'red' : msg.level === 'success' ? 'teal' : 'blue',
            title: module.name,
            message: msg.message,
          });
          break;
        default: {
          const exhaustive: never = msg;
          return exhaustive;
        }
      }
    };
    window.addEventListener('message', onMessage);
    return () => window.removeEventListener('message', onMessage);
  }, [origin, module.key, module.name, navigate, sendContext]);

  // Re-send context on language / theme / user / path changes once the module is ready.
  useEffect(() => {
    if (ready) void sendContext();
  }, [ready, sendContext, i18n.resolvedLanguage, colorScheme, me, subpath]);

  // ...and on every token rotation.
  useEffect(
    () =>
      tokenStore.subscribe((token) => {
        if (token && ready) void sendContext();
      }),
    [ready, sendContext],
  );

  useEffect(() => {
    if (ready) return;
    const id = window.setTimeout(() => setTimedOut(true), READY_TIMEOUT_MS);
    return () => window.clearTimeout(id);
  }, [ready, reloadKey]);

  // An iframe cannot report its HTTP status, so probe the UI entry point: when the module is stopped the gateway
  // answers 502/503/504 and we can say so right away instead of waiting for READY_TIMEOUT_MS.
  // Only same-origin UIs (served through the gateway) can be probed without CORS.
  useEffect(() => {
    if (origin !== window.location.origin) return;
    const controller = new AbortController();
    fetch(uiUrl.split('#')[0], { cache: 'no-store', credentials: 'same-origin', signal: controller.signal })
      .then((res) => {
        if (isModuleDownStatus(res.status)) setOffline(true);
      })
      .catch(() => {
        if (!controller.signal.aborted) setOffline(true);
      });
    return () => controller.abort();
  }, [uiUrl, origin, reloadKey]);

  const reload = () => {
    setReady(false);
    setTimedOut(false);
    setOffline(false);
    setReloadKey((k) => k + 1);
  };

  return (
    <Stack gap={0} h="calc(100dvh - var(--app-shell-header-height, 60px))">
      <Group
        h={TOOLBAR_HEIGHT}
        px="md"
        justify="space-between"
        wrap="nowrap"
        style={{ borderBottom: '1px solid var(--mantine-color-default-border)', flexShrink: 0 }}
      >
        <Group gap="xs" wrap="nowrap" style={{ minWidth: 0 }}>
          <ModuleIcon icon={module.icon} size={18} stroke={1.6} />
          <Text fw={600} truncate>
            {module.name}
          </Text>
          {activeItem && (
            <Text c="dimmed" truncate>
              / {menuItemLabel(module.key, activeItem)}
            </Text>
          )}
        </Group>
        <Tooltip label={t('modules:host.reload')}>
          <ActionIcon variant="subtle" color="gray" onClick={reload} aria-label={t('modules:host.reload')}>
            <IconRefresh size={18} />
          </ActionIcon>
        </Tooltip>
      </Group>
      <Box pos="relative" style={{ flex: 1, minHeight: 0 }}>
        <LoadingOverlay
          visible={!ready && !timedOut && !offline}
          overlayProps={{ blur: 2 }}
          loaderProps={{ type: 'dots' }}
        />
        {offline && !ready && (
          <Alert
            color="red"
            icon={<IconPlugConnectedX size={18} />}
            title={t('modules:host.offlineTitle')}
            m="md"
            pos="absolute"
            style={{ zIndex: 2, left: 0, right: 0 }}
          >
            <Group justify="space-between" wrap="wrap">
              <Text size="sm">{t('modules:host.offlineDescription', { name: module.name })}</Text>
              <Button size="xs" variant="light" color="red" onClick={reload}>
                {t('common:actions.retry')}
              </Button>
            </Group>
          </Alert>
        )}
        {timedOut && !ready && !offline && (
          <Alert
            color="orange"
            icon={<IconAlertTriangle size={18} />}
            title={t('modules:host.notRespondingTitle')}
            m="md"
            pos="absolute"
            style={{ zIndex: 2, left: 0, right: 0 }}
          >
            <Group justify="space-between" wrap="wrap">
              <Text size="sm">{t('modules:host.notRespondingDescription')}</Text>
              <Button size="xs" variant="light" color="orange" onClick={reload}>
                {t('common:actions.retry')}
              </Button>
            </Group>
          </Alert>
        )}
        {/*
          allow-same-origin is required because module UIs are served same-origin through the gateway
          (/api/modules/<prefix>/ui/...) and call their API with the bearer token. Combined with
          allow-scripts this means the sandbox is not a hard security boundary for same-origin modules:
          only register modules you trust. The postMessage bridge still pins source window + origin.
        */}
        <iframe
          key={reloadKey}
          ref={frameRef}
          src={src}
          title={module.name}
          className="olympus-module-frame"
          sandbox="allow-scripts allow-same-origin allow-forms allow-popups allow-downloads"
          referrerPolicy="same-origin"
        />
      </Box>
    </Stack>
  );
}
