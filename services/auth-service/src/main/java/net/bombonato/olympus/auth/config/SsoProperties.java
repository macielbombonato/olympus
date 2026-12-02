package net.bombonato.olympus.auth.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** {@code olympus.auth.sso.*} — SSO (OIDC) settings. Providers themselves are configured in the database (admin UI). */
@ConfigurationProperties(prefix = "olympus.auth.sso")
public class SsoProperties {

    /**
     * Accept {@code http://} issuers (local mock IdP only). Off by default: a real issuer must be HTTPS, otherwise
     * the discovery document and the JWKS could be tampered with in transit.
     */
    private boolean allowInsecureIssuer;

    public boolean isAllowInsecureIssuer() {
        return allowInsecureIssuer;
    }

    public void setAllowInsecureIssuer(boolean allowInsecureIssuer) {
        this.allowInsecureIssuer = allowInsecureIssuer;
    }
}
