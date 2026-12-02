/** Codes the auth service puts in `/login?sso_error=<code>` (mirrors the backend `SsoError` enum). */
export const SSO_ERROR_CODES = [
  'cancelled',
  'invalid_request',
  'provider_unavailable',
  'email_not_verified',
  'not_allowed',
  'rate_limited',
] as const;

export type SsoErrorCode = (typeof SSO_ERROR_CODES)[number];

/** Server codes plus the client-side failures: the ticket exchange failed, or the code is not one we know. */
export type SsoFailure = SsoErrorCode | 'session' | 'unknown';

export function parseSsoError(raw: string | null): SsoFailure | null {
  if (raw == null) return null;
  return (SSO_ERROR_CODES as readonly string[]).includes(raw) ? (raw as SsoErrorCode) : 'unknown';
}

export function ssoErrorKey(failure: SsoFailure): string {
  switch (failure) {
    case 'cancelled':
      return 'auth:login.ssoErrors.cancelled';
    case 'invalid_request':
      return 'auth:login.ssoErrors.invalid_request';
    case 'provider_unavailable':
      return 'auth:login.ssoErrors.provider_unavailable';
    case 'email_not_verified':
      return 'auth:login.ssoErrors.email_not_verified';
    case 'not_allowed':
      return 'auth:login.ssoErrors.not_allowed';
    case 'rate_limited':
      return 'auth:login.ssoErrors.rate_limited';
    case 'session':
      return 'auth:login.ssoErrors.session';
    case 'unknown':
      return 'auth:login.ssoErrors.unknown';
    default: {
      const unhandled: never = failure;
      return unhandled;
    }
  }
}
