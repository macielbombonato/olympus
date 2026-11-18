import { useEffect } from 'react';
import { useQuery } from '@tanstack/react-query';
import { coreApi } from '../api/core';
import { qk, queryClient } from '../api/queryClient';
import type { Branding } from '../api/types';
import { DEFAULT_APP_NAME, DEFAULT_PALETTE_ID, MAX_APP_NAME_LENGTH, isPaletteId } from './palettes';
import { formatTitle } from './title';

const STORAGE_KEY = 'olympus.branding';

export const DEFAULT_BRANDING: Branding = { appName: DEFAULT_APP_NAME, paletteId: DEFAULT_PALETTE_ID };

/** Defensive parse of whatever the server (or localStorage) gave us. */
export function sanitizeBranding(value: unknown): Branding {
  if (!value || typeof value !== 'object') return DEFAULT_BRANDING;
  const v = value as Record<string, unknown>;
  const name = typeof v.appName === 'string' ? v.appName.trim().slice(0, MAX_APP_NAME_LENGTH) : '';
  return {
    appName: name || DEFAULT_APP_NAME,
    paletteId: isPaletteId(v.paletteId) ? v.paletteId : DEFAULT_PALETTE_ID,
  };
}

function readCache(): Branding | undefined {
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    return raw ? sanitizeBranding(JSON.parse(raw)) : undefined;
  } catch {
    return undefined;
  }
}

function writeCache(branding: Branding) {
  try {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(branding));
  } catch {
    /* storage unavailable: the next load simply fetches again */
  }
}

/** Stores a freshly saved branding in the query cache and in the localStorage warm-start cache. */
export function setBrandingData(branding: Branding) {
  const clean = sanitizeBranding(branding);
  writeCache(clean);
  queryClient.setQueryData(qk.branding, clean);
}

/**
 * Platform branding (application name + palette). Loaded once at boot from the small public
 * `GET /api/core/branding`, so the login page and the tab title are branded before sign-in. The last known value
 * is kept in localStorage purely to avoid a flash of the default branding on reload.
 */
export function usePlatformBranding(): Branding {
  const { data } = useQuery({
    queryKey: qk.branding,
    queryFn: async () => {
      const fresh = sanitizeBranding(await coreApi.branding());
      writeCache(fresh);
      return fresh;
    },
    initialData: readCache,
    initialDataUpdatedAt: 0,
    staleTime: 5 * 60_000,
    retry: false,
  });
  return data ?? DEFAULT_BRANDING;
}

// The title of the page currently mounted (null on pages that do not register one).
let currentPageTitle: string | null = null;

function applyTitle(appName: string) {
  if (typeof document !== 'undefined') document.title = formatTitle(currentPageTitle, appName);
}

/** Keeps the browser tab titled with the application name when no page title is registered (e.g. login boot). */
export function useBaseDocumentTitle() {
  const { appName } = usePlatformBranding();
  useEffect(() => applyTitle(appName), [appName]);
}

/** Sets the tab title to `{title} · {AppName}` (just `{AppName}` when `title` is empty). */
export function useBrandedTitle(title?: string | null) {
  const { appName } = usePlatformBranding();
  useEffect(() => {
    currentPageTitle = title ?? null;
    applyTitle(appName);
    return () => {
      currentPageTitle = null;
      applyTitle(appName);
    };
  }, [title, appName]);
}
