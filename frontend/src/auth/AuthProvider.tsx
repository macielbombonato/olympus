import { createContext, useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { notifications } from '@mantine/notifications';
import { authApi } from '../api/auth';
import { onTokensRefreshed, refreshSession, setSessionExpiredHandler } from '../api/client';
import { queryClient } from '../api/queryClient';
import type { LoginRequest, Me, TokenResponse } from '../api/types';
import i18n, { changeLanguage, isSupportedLanguage } from '../i18n';
import { hasAnyPermission, hasPermission } from './permissions';
import { tokenStore } from './tokenStore';

export type AuthStatus = 'loading' | 'authenticated' | 'anonymous';

export interface AuthContextValue {
  status: AuthStatus;
  me: Me | null;
  login: (req: LoginRequest) => Promise<Me>;
  logout: () => Promise<void>;
  /** Replaces the session with a new TokenResponse (e.g. after switching tenant). */
  applyTokenResponse: (tr: TokenResponse) => void;
  reloadMe: () => Promise<Me | null>;
  setMe: (me: Me) => void;
  hasPermission: (permission: string) => boolean;
  hasAny: (permissions: readonly string[]) => boolean;
}

export const AuthContext = createContext<AuthContextValue | null>(null);

/** Refresh this long before `exp` so requests never race the expiry. */
const REFRESH_LEAD_MS = 60_000;

export function AuthProvider({ children }: { children: ReactNode }) {
  const [status, setStatus] = useState<AuthStatus>(() =>
    tokenStore.getRefreshToken() ? 'loading' : 'anonymous',
  );
  const [me, setMeState] = useState<Me | null>(null);
  const timer = useRef<number | undefined>(undefined);

  const dropSession = useCallback((expired: boolean) => {
    tokenStore.clear();
    setMeState(null);
    setStatus('anonymous');
    queryClient.clear();
    if (expired) {
      notifications.show({
        id: 'session-expired',
        color: 'orange',
        title: i18n.t('auth:session.expiredTitle'),
        message: i18n.t('auth:session.expiredMessage'),
      });
    }
  }, []);

  const applyTokenResponse = useCallback((tr: TokenResponse) => {
    tokenStore.setTokens(tr);
    setMeState(tr.user);
    setStatus('authenticated');
  }, []);

  const reloadMe = useCallback(async () => {
    try {
      const fresh = await authApi.me();
      setMeState(fresh);
      return fresh;
    } catch {
      return null;
    }
  }, []);

  // Bootstrap: resume the session from the stored refresh token.
  useEffect(() => {
    if (!tokenStore.getRefreshToken()) return;
    let cancelled = false;
    refreshSession()
      .then((tr) => {
        if (cancelled) return;
        setMeState(tr.user);
        setStatus('authenticated');
        void reloadMe();
      })
      .catch(() => {
        if (!cancelled) dropSession(false);
      });
    return () => {
      cancelled = true;
    };
  }, [dropSession, reloadMe]);

  // Every rotation (interceptor, proactive timer, module bridge) carries a fresh `user`.
  useEffect(
    () =>
      onTokensRefreshed((tr) => {
        if (tr.user) setMeState(tr.user);
      }),
    [],
  );

  useEffect(() => {
    setSessionExpiredHandler(() => dropSession(true));
    return () => setSessionExpiredHandler(null);
  }, [dropSession]);

  // Proactive refresh shortly before `exp`.
  useEffect(() => {
    const schedule = () => {
      window.clearTimeout(timer.current);
      const ms = tokenStore.msUntilExpiry();
      if (ms == null || !tokenStore.getRefreshToken()) return;
      const delay = Math.max(5_000, ms - REFRESH_LEAD_MS);
      timer.current = window.setTimeout(() => {
        refreshSession().catch(() => dropSession(true));
      }, delay);
    };
    schedule();
    const unsubscribe = tokenStore.subscribe(schedule);
    const onVisible = () => {
      if (document.visibilityState === 'visible' && tokenStore.getRefreshToken() && !tokenStore.isAccessTokenFresh(REFRESH_LEAD_MS)) {
        refreshSession().catch(() => dropSession(true));
      }
    };
    document.addEventListener('visibilitychange', onVisible);
    return () => {
      unsubscribe();
      window.clearTimeout(timer.current);
      document.removeEventListener('visibilitychange', onVisible);
    };
  }, [dropSession]);

  // Logout in another tab removes the refresh token → end this tab's session too.
  useEffect(() => {
    const onStorage = (e: StorageEvent) => {
      if (e.key === tokenStore.storageKey && e.newValue == null && status === 'authenticated') {
        dropSession(false);
      }
    };
    window.addEventListener('storage', onStorage);
    return () => window.removeEventListener('storage', onStorage);
  }, [dropSession, status]);

  const login = useCallback(
    async (req: LoginRequest) => {
      const tr = await authApi.login(req);
      queryClient.clear();
      applyTokenResponse(tr);
      if (tr.user.locale && isSupportedLanguage(tr.user.locale)) {
        void changeLanguage(tr.user.locale);
      }
      return tr.user;
    },
    [applyTokenResponse],
  );

  const logout = useCallback(async () => {
    const refreshToken = tokenStore.getRefreshToken();
    if (refreshToken) {
      try {
        await authApi.logout(refreshToken);
      } catch {
        /* best effort: the local session is dropped anyway */
      }
    }
    dropSession(false);
  }, [dropSession]);

  const value = useMemo<AuthContextValue>(
    () => ({
      status,
      me,
      login,
      logout,
      applyTokenResponse,
      reloadMe,
      setMe: setMeState,
      hasPermission: (p) => hasPermission(me, p),
      hasAny: (ps) => hasAnyPermission(me, ps),
    }),
    [status, me, login, logout, applyTokenResponse, reloadMe],
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}
