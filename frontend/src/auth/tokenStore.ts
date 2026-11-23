import type { JwtClaims, TokenResponse } from '../api/types';
import { decodeJwt } from './jwt';

/*
 * Token storage strategy
 * ----------------------
 * - The ACCESS token lives only in memory (this module), so it never touches persistent storage
 *   and disappears when the tab closes.
 * - The REFRESH token is kept in localStorage so a reload / new tab can resume the session.
 *
 * Trade-off: an httpOnly cookie would hide the refresh token from JavaScript (XSS), but the Olympus
 * API is purely token-based (bearer + JSON body for /auth/refresh, no cookie session and no CSRF
 * protection), so we accept localStorage and mitigate the risk with: a short access-token TTL
 * (15 min by default), refresh-token ROTATION on every use (we always store the new one), and
 * server-side REUSE DETECTION (replaying an old refresh token revokes the whole session family).
 * A strict CSP in nginx further reduces the XSS surface.
 */

const REFRESH_KEY = 'olympus.refreshToken';

type Listener = (accessToken: string | null) => void;

let accessToken: string | null = null;
let claims: JwtClaims | null = null;
const listeners = new Set<Listener>();

function notify() {
  listeners.forEach((l) => l(accessToken));
}

export const tokenStore = {
  getAccessToken(): string | null {
    return accessToken;
  },
  getClaims(): JwtClaims | null {
    return claims;
  },
  getRefreshToken(): string | null {
    try {
      return localStorage.getItem(REFRESH_KEY);
    } catch {
      return null;
    }
  },
  /** Milliseconds until the access token expires (negative when expired, null when absent). */
  msUntilExpiry(): number | null {
    if (!claims?.exp) return null;
    return claims.exp * 1000 - Date.now();
  },
  isAccessTokenFresh(minValidityMs = 30_000): boolean {
    const ms = this.msUntilExpiry();
    return accessToken != null && ms != null && ms > minValidityMs;
  },
  setTokens(tr: Pick<TokenResponse, 'accessToken' | 'refreshToken'>) {
    accessToken = tr.accessToken;
    claims = decodeJwt(tr.accessToken);
    try {
      // nosemgrep: olympus-token-in-local-storage -- accepted and documented above (ADR 0005): short access TTL, refresh rotation, strict CSP.
      localStorage.setItem(REFRESH_KEY, tr.refreshToken);
    } catch {
      /* storage unavailable (private mode): session survives only in memory */
    }
    notify();
  },
  clear() {
    accessToken = null;
    claims = null;
    try {
      localStorage.removeItem(REFRESH_KEY);
    } catch {
      /* ignore */
    }
    notify();
  },
  subscribe(listener: Listener): () => void {
    listeners.add(listener);
    return () => listeners.delete(listener);
  },
  storageKey: REFRESH_KEY,
};
