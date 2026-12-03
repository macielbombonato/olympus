package net.bombonato.olympus.auth.sso;

import org.springframework.security.oauth2.core.oidc.user.OidcUser;

import net.bombonato.olympus.auth.support.Texts;

/**
 * The identity claims the login rules use, already validated by Spring (ID token signature, issuer, audience, nonce).
 *
 * @param mockIdp simulated IdP named by the local mock OIDC server ({@link #MOCK_CLAIM}); {@code null} for a real IdP
 */
public record SsoClaims(String subject, String email, boolean emailVerified, String hostedDomain, String mockIdp) {

    /** Google Workspace domain claim. */
    public static final String HOSTED_DOMAIN = "hd";

    /** Custom claim emitted ONLY by the local mock OIDC server (docker/mock-oidc); its value names the simulated IdP. */
    public static final String MOCK_CLAIM = "olympus_sso_mock";

    public SsoClaims(String subject, String email, boolean emailVerified, String hostedDomain) {
        this(subject, email, emailVerified, hostedDomain, null);
    }

    public static SsoClaims from(OidcUser user) {
        return new SsoClaims(user.getSubject(), user.getEmail(), Boolean.TRUE.equals(user.getEmailVerified()),
                user.getClaimAsString(HOSTED_DOMAIN), Texts.limit(user.getClaimAsString(MOCK_CLAIM), 32));
    }

    /** The token came from the local mock, not from a real identity provider. */
    public boolean isMock() {
        return !Texts.blank(mockIdp);
    }
}
