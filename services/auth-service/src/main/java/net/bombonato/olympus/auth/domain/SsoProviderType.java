package net.bombonato.olympus.auth.domain;

/**
 * Protocol of an SSO provider. Only OpenID Connect today (Google, Okta, Salesforce, and any other standard OIDC issuer
 * are pure configuration); a new protocol needs a new constant, a migration widening {@code sso_provider_type_ck} and
 * a branch in every exhaustive switch over this enum.
 */
public enum SsoProviderType {
    OIDC
}
