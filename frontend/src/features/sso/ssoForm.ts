import type { AccessibleTenant, SsoProvider, SsoProviderRequest } from '../../api/types';

export const SSO_KEY_PATTERN = /^[A-Za-z0-9][A-Za-z0-9-]{0,62}$/;
export const DEFAULT_SSO_SCOPES = 'openid email profile';

export type SsoFormValues = SsoProviderRequest;

export function initialValues(provider: SsoProvider | null, canGlobal: boolean, homeTenantId: string | null): SsoFormValues {
  if (provider) {
    return {
      key: provider.key,
      type: provider.type,
      displayName: provider.displayName,
      issuerUri: provider.issuerUri,
      clientId: provider.clientId,
      clientSecret: '',
      scopes: provider.scopes,
      enabled: provider.enabled,
      global: provider.global,
      tenantId: provider.tenantId,
      allowedHostedDomain: provider.allowedHostedDomain ?? '',
    };
  }
  return {
    key: '',
    type: 'OIDC',
    displayName: '',
    issuerUri: '',
    clientId: '',
    clientSecret: '',
    scopes: DEFAULT_SSO_SCOPES,
    enabled: true,
    global: false,
    tenantId: canGlobal ? null : homeTenantId,
    allowedHostedDomain: '',
  };
}

const blankToNull = (v: string | null) => (v && v.trim() ? v.trim() : null);

/** Trims the values; a global provider carries no tenant. A blank secret is sent as-is (backend keeps the stored one). */
export function toRequest(values: SsoFormValues): SsoProviderRequest {
  return {
    ...values,
    key: values.key.trim(),
    displayName: values.displayName.trim(),
    issuerUri: values.issuerUri.trim(),
    clientId: values.clientId.trim(),
    scopes: values.scopes.trim() || DEFAULT_SSO_SCOPES,
    tenantId: values.global ? null : values.tenantId,
    allowedHostedDomain: blankToNull(values.allowedHostedDomain),
  };
}

/** UX check only: the backend decides whether plain http is allowed (OLYMPUS_SSO_ALLOW_INSECURE_ISSUER). */
export function isHttpUrl(value: string): boolean {
  try {
    const { protocol } = new URL(value.trim());
    return protocol === 'https:' || protocol === 'http:';
  } catch {
    return false;
  }
}

export function sortProviders(list: readonly SsoProvider[]): SsoProvider[] {
  return [...list].sort(
    (a, b) => a.displayName.localeCompare(b.displayName, undefined, { sensitivity: 'base' }) || a.key.localeCompare(b.key),
  );
}

/** Accessible tenants as select options, alphabetical by name. */
export function tenantSelectOptions(tenants: readonly AccessibleTenant[]): { value: string; label: string }[] {
  return [...tenants]
    .sort((a, b) => a.name.localeCompare(b.name, undefined, { sensitivity: 'base' }))
    .map((tn) => ({ value: tn.id, label: `${tn.name} (${tn.key})` }));
}
