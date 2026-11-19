import { useEffect } from 'react';
import { useQuery } from '@tanstack/react-query';
import { authApi } from '../api/auth';
import { qk } from '../api/queryClient';
import type { Branding } from '../api/types';
import { useBrandingContext } from './BrandingContext';
import { DEFAULT_ICON_ID, isAppIconId } from './icons';
import { DEFAULT_APP_NAME, DEFAULT_PALETTE_ID, MAX_APP_NAME_LENGTH, isPaletteId } from './palettes';
import { formatTitle } from './title';

/** Last branding of the default tenant (pre-login warm start). */
const DEFAULT_CACHE_KEY = 'olympus.branding.default';
/** Branding of the signed-in tenant, used only while the session is resuming after a reload. */
const SESSION_CACHE_KEY = 'olympus.branding.session';

export const DEFAULT_BRANDING: Branding = {
  appName: DEFAULT_APP_NAME,
  paletteId: DEFAULT_PALETTE_ID,
  iconId: DEFAULT_ICON_ID,
};

/** Defensive parse of whatever the server (or localStorage) gave us. */
export function sanitizeBranding(value: unknown): Branding {
  if (!value || typeof value !== 'object') return DEFAULT_BRANDING;
  const v = value as Record<string, unknown>;
  const name = typeof v.appName === 'string' ? v.appName.trim().slice(0, MAX_APP_NAME_LENGTH) : '';
  const icon = typeof v.iconId === 'string' ? v.iconId.trim().toLowerCase() : '';
  return {
    appName: name || DEFAULT_APP_NAME,
    paletteId: isPaletteId(v.paletteId) ? v.paletteId : DEFAULT_PALETTE_ID,
    iconId: isAppIconId(icon) ? icon : DEFAULT_ICON_ID,
  };
}

export interface BrandingSources {
  /** Tenant of the signed-in session (`me.tenant`), if any. */
  sessionTenant?: Branding | null;
  /** True while a stored session is being resumed (no `me` yet). */
  sessionResuming?: boolean;
  /** Cached branding of the session being resumed. */
  sessionCache?: Branding | null;
  /** Branding of the tenant key typed on the login page. */
  loginPreview?: Branding | null;
  /** Public branding of the default tenant. */
  defaultTenant?: Branding | null;
}

/**
 * Which branding the shell shows. The signed-in tenant always wins, so after a tenant switch nothing of the previous
 * tenant survives; before login it is the typed tenant key, otherwise the default tenant.
 */
export function resolveBranding(s: BrandingSources): Branding {
  if (s.sessionTenant) return sanitizeBranding(s.sessionTenant);
  if (s.sessionResuming && s.sessionCache) return s.sessionCache;
  if (s.loginPreview) return sanitizeBranding(s.loginPreview);
  return s.defaultTenant ? sanitizeBranding(s.defaultTenant) : DEFAULT_BRANDING;
}

function readCache(key: string): Branding | undefined {
  try {
    const raw = localStorage.getItem(key);
    return raw ? sanitizeBranding(JSON.parse(raw)) : undefined;
  } catch {
    return undefined;
  }
}

function writeCache(key: string, branding: Branding | null) {
  try {
    if (branding) localStorage.setItem(key, JSON.stringify(branding));
    else localStorage.removeItem(key);
  } catch {
    /* storage unavailable: the next load simply fetches again */
  }
}

export const readSessionBrandingCache = () => readCache(SESSION_CACHE_KEY);
export const writeSessionBrandingCache = (branding: Branding | null) => writeCache(SESSION_CACHE_KEY, branding);

/**
 * Public branding (`GET /api/auth/tenants/public/branding`) of `tenantKey`, or of the default tenant when the key is
 * empty. Errors (unknown or locked tenant) surface as `isError`; the caller then falls back to the default tenant.
 */
export function usePublicBranding(tenantKey: string, enabled = true) {
  const isDefault = tenantKey === '';
  return useQuery({
    queryKey: qk.publicBranding(tenantKey),
    queryFn: async () => {
      const fresh = sanitizeBranding(await authApi.publicBranding(tenantKey || undefined));
      if (isDefault) writeCache(DEFAULT_CACHE_KEY, fresh);
      return fresh;
    },
    initialData: isDefault ? () => readCache(DEFAULT_CACHE_KEY) : undefined,
    initialDataUpdatedAt: 0,
    enabled,
    staleTime: 5 * 60_000,
    retry: false,
  });
}

/** Branding currently applied to the shell (application name, icon and palette). */
export function useAppBranding(): Branding {
  return useBrandingContext().branding;
}

// The title of the page currently mounted (null on pages that do not register one).
let currentPageTitle: string | null = null;

function applyTitle(appName: string) {
  if (typeof document !== 'undefined') document.title = formatTitle(currentPageTitle, appName);
}

/** Keeps the browser tab titled with the application name when no page title is registered (e.g. login boot). */
export function useBaseDocumentTitle(appName: string) {
  useEffect(() => applyTitle(appName), [appName]);
}

/** Sets the tab title to `{title} · {AppName}` (just `{AppName}` when `title` is empty). */
export function useBrandedTitle(title?: string | null) {
  const { appName } = useAppBranding();
  useEffect(() => {
    currentPageTitle = title ?? null;
    applyTitle(appName);
    return () => {
      currentPageTitle = null;
      applyTitle(appName);
    };
  }, [title, appName]);
}
