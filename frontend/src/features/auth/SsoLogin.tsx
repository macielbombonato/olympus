import { useEffect, useRef, useState } from 'react';
import { Button, Divider, Stack } from '@mantine/core';
import { IconKey } from '@tabler/icons-react';
import { useQuery } from '@tanstack/react-query';
import { useSearchParams } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { qk, queryClient } from '../../api/queryClient';
import { ssoApi } from '../../api/sso';
import { useAuth } from '../../auth/useAuth';
import { changeLanguage, isSupportedLanguage } from '../../i18n';
import { parseSsoError, ssoErrorKey, type SsoFailure } from './ssoErrors';

/** Buttons of the enabled providers (global ones + those of `tenantKey`). Renders nothing when there are none. */
export function SsoButtons({ tenantKey, disabled }: { tenantKey: string; disabled?: boolean }) {
  const { t } = useTranslation('auth');
  const { data } = useQuery({
    queryKey: qk.publicSso(tenantKey),
    queryFn: () => ssoApi.publicProviders(tenantKey || undefined),
    staleTime: 60_000,
  });
  if (!data?.length) return null;
  return (
    <Stack gap="xs">
      <Divider label={t('login.ssoDivider')} labelPosition="center" />
      {data.map((p) => (
        <Button
          key={p.key}
          component="a"
          href={p.startUrl}
          variant="default"
          fullWidth
          leftSection={<IconKey size={16} />}
          disabled={disabled}
        >
          {t('login.ssoButton', { name: p.displayName })}
        </Button>
      ))}
    </Stack>
  );
}

/**
 * Finishes the redirect flow: `?sso=complete` exchanges the HttpOnly ticket cookie for a session (tokens never
 * travel in the URL); `?sso_error=<code>` becomes a translated message. Both params are removed afterwards.
 */
export function useSsoCompletion(): { completing: boolean; error: string | null } {
  const { t } = useTranslation('auth');
  const { applyTokenResponse } = useAuth();
  const [params, setParams] = useSearchParams();
  const shouldComplete = params.get('sso') === 'complete';
  const [failure, setFailure] = useState<SsoFailure | null>(() => parseSsoError(params.get('sso_error')));
  const [completing, setCompleting] = useState(shouldComplete);
  // The ticket is one-shot and backed by a refresh token: a second exchange (StrictMode re-run) would be reuse.
  const started = useRef(false);

  useEffect(() => {
    if (!params.has('sso') && !params.has('sso_error')) return;
    const next = new URLSearchParams(params);
    next.delete('sso');
    next.delete('sso_error');
    setParams(next, { replace: true });
  }, [params, setParams]);

  useEffect(() => {
    if (!shouldComplete || started.current) return;
    started.current = true;
    ssoApi
      .session()
      .then((tr) => {
        queryClient.clear();
        applyTokenResponse(tr);
        if (tr.user.locale && isSupportedLanguage(tr.user.locale)) void changeLanguage(tr.user.locale);
      })
      .catch(() => setFailure('session'))
      .finally(() => setCompleting(false));
  }, [shouldComplete, applyTokenResponse]);

  return { completing, error: failure ? t(ssoErrorKey(failure)) : null };
}
