package net.bombonato.olympus.auth.sso;

/**
 * Outcome codes sent back to the login page as {@code ?sso_error=<code>}. They are deliberately coarse:
 * {@link #NOT_ALLOWED} covers "no such user", "user locked", "tenant blocked" and "not authorized in this tenant" so the
 * answer never reveals whether an e-mail address has an Olympus account.
 */
public enum SsoError {
    /** The user cancelled (or denied consent) at the identity provider. */
    CANCELLED("cancelled"),
    /** Missing/expired/forged state, provider error response, or a rejected token exchange (signature, nonce, ...). */
    INVALID_REQUEST("invalid_request"),
    /** Unknown or disabled provider, blocked provider tenant, unreachable discovery/JWKS, undecryptable secret. */
    PROVIDER_UNAVAILABLE("provider_unavailable"),
    /** First login with this IdP account and the provider did not assert a verified e-mail. */
    EMAIL_NOT_VERIFIED("email_not_verified"),
    /** No matching active user, tenant not accessible, or hosted domain mismatch. */
    NOT_ALLOWED("not_allowed"),
    /** Too many rejected SSO attempts from this address. */
    RATE_LIMITED("rate_limited");

    private final String code;

    SsoError(String code) {
        this.code = code;
    }

    public String code() {
        return code;
    }
}
