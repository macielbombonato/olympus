import { describe, expect, it } from 'vitest';
import enAuth from '../../i18n/locales/en/auth.json';
import { parseSsoError, SSO_ERROR_CODES, ssoErrorKey, type SsoFailure } from './ssoErrors';

describe('sso error codes', () => {
  it('ignores a missing param and maps unknown codes to "unknown"', () => {
    expect(parseSsoError(null)).toBeNull();
    expect(parseSsoError('not_allowed')).toBe('not_allowed');
    expect(parseSsoError('<script>')).toBe('unknown');
  });

  it('has a translation for every server and client failure', () => {
    const failures: SsoFailure[] = [...SSO_ERROR_CODES, 'session', 'unknown'];
    const messages = enAuth.login.ssoErrors as Record<string, string>;
    for (const failure of failures) {
      const key = ssoErrorKey(failure);
      expect(key).toBe(`auth:login.ssoErrors.${failure}`);
      expect(messages[failure]).toBeTruthy();
    }
  });
});
