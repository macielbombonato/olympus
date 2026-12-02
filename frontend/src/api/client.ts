import axios, { AxiosError, type AxiosRequestConfig, type InternalAxiosRequestConfig } from 'axios';
import { tokenStore } from '../auth/tokenStore';
import type { TokenResponse } from './types';

/** All calls are same-origin; nginx (or the Vite dev proxy) forwards /api to the gateway. */
export const api = axios.create({ baseURL: '/api', timeout: 30_000 });

/** Bare instance (no interceptors) used for the refresh call itself. */
const raw = axios.create({ baseURL: '/api', timeout: 30_000 });

/**
 * Base (relative to /api) of the auth "session" endpoints: login, refresh, logout, password/*,
 * switch-tenant. The gateway strips `/api/auth` and the auth service maps them under `/auth/...`,
 * so the public URLs are `/api/auth/auth/login`, `/api/auth/auth/refresh`, ...
 */
export const AUTH_SESSION_BASE = '/auth/auth';

const AUTH_PUBLIC = [
  `${AUTH_SESSION_BASE}/login`,
  `${AUTH_SESSION_BASE}/refresh`,
  `${AUTH_SESSION_BASE}/logout`,
  `${AUTH_SESSION_BASE}/password/`,
  '/auth/tenants/public/',
  '/auth/sso/public/',
  '/auth/sso/session',
];

function isPublicAuthCall(url?: string): boolean {
  if (!url) return false;
  return AUTH_PUBLIC.some((p) => url.startsWith(p));
}

type RefreshListener = (tr: TokenResponse) => void;
const refreshListeners = new Set<RefreshListener>();
let sessionExpiredHandler: (() => void) | null = null;
let inflight: Promise<TokenResponse> | null = null;

export function onTokensRefreshed(listener: RefreshListener): () => void {
  refreshListeners.add(listener);
  return () => refreshListeners.delete(listener);
}

export function setSessionExpiredHandler(handler: (() => void) | null) {
  sessionExpiredHandler = handler;
}

async function withCrossTabLock<T>(fn: () => Promise<T>): Promise<T> {
  // Serialises refreshes across tabs: with rotation + reuse detection, two tabs refreshing with the
  // same token at once would revoke the session family. Inside the lock we always read the latest
  // refresh token from localStorage (another tab may have rotated it while we waited).
  const locks = typeof navigator !== 'undefined' ? navigator.locks : undefined;
  if (locks?.request) {
    return locks.request('olympus-token-refresh', fn) as Promise<T>;
  }
  return fn();
}

/** Single-flight refresh: concurrent callers share one network request. Always stores the NEW refresh token. */
export function refreshSession(): Promise<TokenResponse> {
  if (inflight) return inflight;
  inflight = withCrossTabLock(async () => {
    const refreshToken = tokenStore.getRefreshToken();
    if (!refreshToken) throw new Error('NO_REFRESH_TOKEN');
    const { data } = await raw.post<TokenResponse>(`${AUTH_SESSION_BASE}/refresh`, { refreshToken });
    tokenStore.setTokens(data);
    refreshListeners.forEach((l) => l(data));
    return data;
  }).finally(() => {
    inflight = null;
  });
  return inflight;
}

/** Returns a token valid for at least `minValidityMs`, refreshing first if needed. */
export async function getFreshAccessToken(minValidityMs = 30_000): Promise<string | null> {
  if (tokenStore.isAccessTokenFresh(minValidityMs)) return tokenStore.getAccessToken();
  if (!tokenStore.getRefreshToken()) return null;
  const tr = await refreshSession();
  return tr.accessToken;
}

api.interceptors.request.use(async (config: InternalAxiosRequestConfig) => {
  if (!isPublicAuthCall(config.url)) {
    let token = tokenStore.getAccessToken();
    if (token && !tokenStore.isAccessTokenFresh(5_000) && tokenStore.getRefreshToken()) {
      try {
        token = (await refreshSession()).accessToken;
      } catch {
        /* the 401 handler below decides what to do */
      }
    }
    if (token) config.headers.set('Authorization', `Bearer ${token}`);
  }
  return config;
});

interface RetriableConfig extends AxiosRequestConfig {
  _retry?: boolean;
}

api.interceptors.response.use(
  (r) => r,
  async (error: AxiosError) => {
    const config = error.config as RetriableConfig | undefined;
    if (
      error.response?.status === 401 &&
      config &&
      !config._retry &&
      !isPublicAuthCall(config.url) &&
      tokenStore.getRefreshToken()
    ) {
      config._retry = true;
      try {
        const tr = await refreshSession();
        config.headers = { ...(config.headers ?? {}), Authorization: `Bearer ${tr.accessToken}` };
        return api.request(config);
      } catch (refreshError) {
        tokenStore.clear();
        sessionExpiredHandler?.();
        return Promise.reject(refreshError);
      }
    }
    return Promise.reject(error);
  },
);
