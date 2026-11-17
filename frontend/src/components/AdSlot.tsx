import { useEffect, useRef } from 'react';
import { Box, Text } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import type { MeTenant } from '../api/types';

let adsScriptClient: string | null = null;

function ensureAdsScript(client: string) {
  if (adsScriptClient === client) return;
  adsScriptClient = client;
  const s = document.createElement('script');
  s.async = true;
  s.crossOrigin = 'anonymous';
  s.src = `https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js?client=${encodeURIComponent(client)}`;
  document.head.appendChild(s);
}

/** Unobtrusive AdSense slot (feature parity with Apolo); renders nothing unless the tenant enables ads. */
export function AdSlot({ tenant }: { tenant: MeTenant }) {
  const { t } = useTranslation('common');
  const pushed = useRef(false);
  const enabled = tenant.showAds && !!tenant.adClient && !!tenant.adSlot;

  useEffect(() => {
    if (!enabled || pushed.current || !tenant.adClient) return;
    ensureAdsScript(tenant.adClient);
    try {
      (window.adsbygoogle = window.adsbygoogle ?? []).push({});
      pushed.current = true;
    } catch {
      /* ad blockers: ignore */
    }
  }, [enabled, tenant.adClient]);

  if (!enabled) return null;
  return (
    <Box component="aside" aria-label={t('common:ads.label')} mt="xl">
      <Text size="xs" c="dimmed" mb={4}>
        {t('common:ads.label')}
      </Text>
      <ins
        className="adsbygoogle olympus-ad-slot"
        data-ad-client={tenant.adClient ?? undefined}
        data-ad-slot={tenant.adSlot ?? undefined}
        data-ad-format="auto"
        data-full-width-responsive="true"
      />
    </Box>
  );
}
