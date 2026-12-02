import { describe, expect, it } from 'vitest';
import type { SsoProvider } from '../../api/types';
import { makeAccessibleTenant } from '../../test/mb-cov/fixtures';
import { DEFAULT_SSO_SCOPES, initialValues, isHttpUrl, sortProviders, tenantSelectOptions, toRequest } from './ssoForm';

function provider(partial: Partial<SsoProvider> = {}): SsoProvider {
  return {
    id: 'p1',
    key: 'google',
    type: 'OIDC',
    displayName: 'Google',
    issuerUri: 'https://accounts.google.com',
    clientId: 'cid',
    clientSecretSet: true,
    scopes: 'openid email',
    enabled: true,
    global: false,
    tenantId: 'ten-1',
    tenantKey: 'acme',
    tenantName: 'Acme',
    allowedHostedDomain: null,
    redirectUri: 'https://olympus.test/api/auth/sso/google/callback',
    editable: true,
    createdAt: null,
    updatedAt: null,
    ...partial,
  };
}

describe('sso provider form', () => {
  it('starts a new provider in the home tenant unless the operator manages globals', () => {
    expect(initialValues(null, false, 'home').tenantId).toBe('home');
    expect(initialValues(null, true, 'home')).toMatchObject({ tenantId: null, scopes: DEFAULT_SSO_SCOPES, enabled: true });
  });

  it('never pre-fills the secret when editing', () => {
    const values = initialValues(provider(), true, null);
    expect(values.clientSecret).toBe('');
    expect(values.allowedHostedDomain).toBe('');
    expect(values.tenantId).toBe('ten-1');
  });

  it('trims the request and drops the tenant of a global provider', () => {
    const body = toRequest({
      ...initialValues(provider({ allowedHostedDomain: ' acme.com ' }), true, null),
      key: ' google ',
      scopes: '  ',
      global: true,
    });
    expect(body).toMatchObject({ key: 'google', scopes: DEFAULT_SSO_SCOPES, tenantId: null, allowedHostedDomain: 'acme.com' });
    expect(toRequest({ ...initialValues(null, false, 't'), allowedHostedDomain: ' ' }).allowedHostedDomain).toBeNull();
  });

  it('accepts only http(s) issuer URLs', () => {
    expect(isHttpUrl('https://login.salesforce.com')).toBe(true);
    expect(isHttpUrl('http://localhost:9000')).toBe(true);
    expect(isHttpUrl('ftp://x')).toBe(false);
    expect(isHttpUrl('not a url')).toBe(false);
  });

  it('sorts providers and tenants alphabetically', () => {
    const sorted = sortProviders([provider({ id: 'b', displayName: 'okta' }), provider({ id: 'a', displayName: 'Google' })]);
    expect(sorted.map((p) => p.id)).toEqual(['a', 'b']);
    const options = tenantSelectOptions([makeAccessibleTenant({ id: 'z', name: 'Zeta', key: 'z' }), makeAccessibleTenant()]);
    expect(options).toEqual([
      { value: 'ten-1', label: 'Acme (acme)' },
      { value: 'z', label: 'Zeta (z)' },
    ]);
  });
});
