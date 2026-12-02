package net.bombonato.olympus.auth.sso;

import java.util.LinkedHashSet;
import java.util.List;

import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.security.oauth2.core.endpoint.PkceParameterNames;
import org.springframework.security.oauth2.core.oidc.endpoint.OidcParameterNames;

/**
 * An authorization request in flight, kept between {@code /start} and {@code /callback} in an encrypted, HttpOnly
 * cookie (AES-GCM also authenticates it): the service stays stateless and works with several replicas.
 * {@code tenantKey} is only set for global providers (the tenant typed on the login page).
 */
public record PendingLogin(
        String providerKey,
        String tenantKey,
        String state,
        String nonce,
        String codeVerifier,
        String authorizationUri,
        String clientId,
        String redirectUri,
        List<String> scopes,
        long expiresAtEpochSecond) {

    public static PendingLogin of(String providerKey, String tenantKey, OAuth2AuthorizationRequest request,
            long expiresAtEpochSecond) {
        return new PendingLogin(providerKey, tenantKey, request.getState(),
                request.getAttribute(OidcParameterNames.NONCE),
                request.getAttribute(PkceParameterNames.CODE_VERIFIER),
                request.getAuthorizationUri(), request.getClientId(), request.getRedirectUri(),
                List.copyOf(request.getScopes()), expiresAtEpochSecond);
    }

    /** The request as Spring's token exchange expects it (state, redirect URI, nonce and PKCE verifier). */
    public OAuth2AuthorizationRequest toAuthorizationRequest() {
        return OAuth2AuthorizationRequest.authorizationCode()
                .authorizationUri(authorizationUri)
                .clientId(clientId)
                .redirectUri(redirectUri)
                .scopes(new LinkedHashSet<>(scopes == null ? List.of() : scopes))
                .state(state)
                .attributes(attributes -> {
                    attributes.put(OAuth2ParameterNames.REGISTRATION_ID, providerKey);
                    if (nonce != null) {
                        attributes.put(OidcParameterNames.NONCE, nonce);
                    }
                    if (codeVerifier != null) {
                        attributes.put(PkceParameterNames.CODE_VERIFIER, codeVerifier);
                    }
                })
                .build();
    }
}
