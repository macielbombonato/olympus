import type { Me } from '../api/types';

/* Module UI bridge (iframe + postMessage) — see docs/api-contract.md. Pure helpers, unit-tested. */

export type NotifyLevel = 'info' | 'error' | 'success';

export type ModuleMessage =
  | { type: 'olympus:ready' }
  | { type: 'olympus:token-request' }
  | { type: 'olympus:navigate'; path: string; scope?: 'module' | 'host' }
  | { type: 'olympus:notify'; level: NotifyLevel; message: string };

export interface ContextMessage {
  type: 'olympus:context';
  token: string;
  user: Me;
  locale: string;
  colorScheme: 'light' | 'dark';
  apiBase: string;
  path: string;
}

const MAX_MESSAGE_LENGTH = 500;
const LEVELS: readonly NotifyLevel[] = ['info', 'error', 'success'];

function isRecord(v: unknown): v is Record<string, unknown> {
  return typeof v === 'object' && v !== null && !Array.isArray(v);
}

/** Validates the payload shape of an incoming module message; returns null for anything unexpected. */
export function parseModuleMessage(data: unknown): ModuleMessage | null {
  if (!isRecord(data) || typeof data.type !== 'string') return null;
  switch (data.type) {
    case 'olympus:ready':
      return { type: 'olympus:ready' };
    case 'olympus:token-request':
      return { type: 'olympus:token-request' };
    case 'olympus:navigate': {
      if (typeof data.path !== 'string' || data.path.length > 2048) return null;
      const scope = data.scope === 'host' ? 'host' : 'module';
      return { type: 'olympus:navigate', path: data.path, scope };
    }
    case 'olympus:notify': {
      if (typeof data.message !== 'string' || !data.message.trim()) return null;
      const level = LEVELS.includes(data.level as NotifyLevel) ? (data.level as NotifyLevel) : 'info';
      return { type: 'olympus:notify', level, message: data.message.slice(0, MAX_MESSAGE_LENGTH) };
    }
    default:
      return null;
  }
}

/** Accept only messages coming from the module iframe's window AND its origin. */
export function isTrustedSource(
  event: Pick<MessageEvent, 'origin' | 'source'>,
  frameWindow: Window | null | undefined,
  expectedOrigin: string,
): boolean {
  return !!frameWindow && event.source === frameWindow && event.origin === expectedOrigin;
}

/** Absolute origin of the module UI (uiUrl may be relative, e.g. `/api/modules/example/ui/index.html`). */
export function resolveModuleOrigin(uiUrl: string, base: string): string {
  return new URL(uiUrl, base).origin;
}

/** Normalises a module sub-path: no leading/trailing slashes, no `..` segments. */
export function normalizeSubpath(path: string): string {
  return path
    .split('/')
    .filter((seg) => seg && seg !== '.' && seg !== '..')
    .join('/');
}

/** Gateway answers for a module that is stopped, unreachable or too slow (see the gateway's ModuleUnavailableFilter). */
export function isModuleDownStatus(status: number): boolean {
  return status === 502 || status === 503 || status === 504;
}

export function buildIframeSrc(uiUrl: string, subpath: string): string {
  const base = uiUrl.split('#')[0];
  return `${base}#/${normalizeSubpath(subpath)}`;
}

/**
 * Maps `olympus:navigate` to a host route. Default scope "module": the path is relative to the
 * module (`tasks/42` → `/m/<key>/tasks/42`). With `scope: "host"` an absolute host path is allowed
 * (`/users`), but protocol-relative / external URLs are rejected.
 */
export function resolveNavigateTarget(moduleKey: string, path: string, scope: 'module' | 'host' = 'module'): string | null {
  if (scope === 'host') {
    if (!path.startsWith('/') || path.startsWith('//') || path.includes('\\')) return null;
    return path;
  }
  const [pathname, ...rest] = path.split(/(?=[?#])/);
  const sub = normalizeSubpath(pathname);
  return `/m/${moduleKey}${sub ? `/${sub}` : ''}${rest.join('')}`;
}

export function moduleApiBase(routePrefix: string): string {
  return `/api/modules/${routePrefix}`;
}
