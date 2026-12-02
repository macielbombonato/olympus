package net.bombonato.olympus.auth.sso;

import org.springframework.security.oauth2.core.oidc.user.OidcUser;

/** The identity claims the login rules use, already validated by Spring (ID token signature, issuer, audience, nonce). */
public record SsoClaims(String subject, String email, boolean emailVerified, String hostedDomain) {

    /** Google Workspace domain claim. */
    public static final String HOSTED_DOMAIN = "hd";

    public static SsoClaims from(OidcUser user) {
        return new SsoClaims(user.getSubject(), user.getEmail(), Boolean.TRUE.equals(user.getEmailVerified()),
                user.getClaimAsString(HOSTED_DOMAIN));
    }
}
