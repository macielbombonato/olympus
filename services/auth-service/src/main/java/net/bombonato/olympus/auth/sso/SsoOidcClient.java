package net.bombonato.olympus.auth.sso;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

import jakarta.servlet.http.HttpServletRequest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.authentication.OAuth2LoginAuthenticationToken;
import org.springframework.security.oauth2.client.endpoint.RestClientAuthorizationCodeTokenResponseClient;
import org.springframework.security.oauth2.client.oidc.authentication.OidcAuthorizationCodeAuthenticationProvider;
import org.springframework.security.oauth2.client.oidc.authentication.OidcIdTokenDecoderFactory;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrations;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationExchange;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationResponse;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtDecoderFactory;
import org.springframework.stereotype.Component;

import net.bombonato.olympus.auth.domain.SsoProvider;
import net.bombonato.olympus.auth.security.CryptoService;

/**
 * Thin adapter over Spring Security's OAuth2 Client used as a library: OIDC discovery
 * ({@link ClientRegistrations#fromIssuerLocation}), the authorization request (state, nonce, PKCE S256) and the
 * code exchange + ID token validation (signature via the provider JWKS, issuer, audience, expiry, nonce). No OIDC
 * protocol step is implemented here.
 */
@Component
public class SsoOidcClient {

    static final Duration DISCOVERY_TTL = Duration.ofHours(1);
    private static final Logger LOG = LoggerFactory.getLogger(SsoOidcClient.class);

    private final CryptoService crypto;
    private final Function<String, ClientRegistration> discovery;
    private final AuthenticationProvider exchange;
    private final Clock clock;
    private final Map<String, Discovered> discovered = new ConcurrentHashMap<>();

    @Autowired
    public SsoOidcClient(CryptoService crypto) {
        this(crypto, SsoOidcClient::discover, defaultExchange(), Clock.systemUTC());
    }

    SsoOidcClient(CryptoService crypto, Function<String, ClientRegistration> discovery, AuthenticationProvider exchange,
            Clock clock) {
        this.crypto = crypto;
        this.discovery = discovery;
        this.exchange = exchange;
        this.clock = clock;
    }

    /** Discovery metadata (cached per issuer for {@link #DISCOVERY_TTL}) + the provider's client settings. */
    public ClientRegistration registration(SsoProvider provider, String redirectUri) {
        ClientRegistration metadata = metadata(provider.getIssuerUri());
        String secret = secret(provider);
        ClientRegistration.Builder builder = ClientRegistration.withClientRegistration(metadata)
                .registrationId(provider.getKey())
                .clientName(provider.getDisplayName())
                .clientId(provider.getClientId())
                .redirectUri(redirectUri)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .scope(SsoScopes.parse(provider.getScopes()))
                .clientSettings(ClientRegistration.ClientSettings.builder().requireProofKey(true).build());
        if (secret == null) {
            builder.clientSecret(null).clientAuthenticationMethod(ClientAuthenticationMethod.NONE);
        } else {
            builder.clientSecret(secret);
            if (ClientAuthenticationMethod.NONE.equals(metadata.getClientAuthenticationMethod())) {
                builder.clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC);
            }
        }
        return builder.build();
    }

    /** New authorization request with a random state, nonce (scope {@code openid}) and PKCE S256 challenge. */
    public OAuth2AuthorizationRequest authorizationRequest(ClientRegistration registration, HttpServletRequest request) {
        DefaultOAuth2AuthorizationRequestResolver resolver =
                new DefaultOAuth2AuthorizationRequestResolver(id -> registration, "/sso");
        OAuth2AuthorizationRequest authorization = resolver.resolve(request, registration.getRegistrationId());
        if (authorization == null) {
            throw new SsoFlowException(SsoError.PROVIDER_UNAVAILABLE);
        }
        return authorization;
    }

    /** Exchanges the code and validates the ID token; any rejection is {@link SsoError#INVALID_REQUEST}. */
    public OidcUser exchange(ClientRegistration registration, OAuth2AuthorizationRequest request, String code, String state) {
        OAuth2AuthorizationResponse response = OAuth2AuthorizationResponse.success(code)
                .state(state)
                .redirectUri(request.getRedirectUri())
                .build();
        Authentication result;
        try {
            result = exchange.authenticate(new OAuth2LoginAuthenticationToken(registration,
                    new OAuth2AuthorizationExchange(request, response)));
        } catch (OAuth2AuthenticationException ex) {
            LOG.warn("SSO token exchange rejected for provider {}: {}", registration.getRegistrationId(),
                    ex.getError().getErrorCode());
            throw new SsoFlowException(SsoError.INVALID_REQUEST);
        } catch (RuntimeException ex) {
            LOG.warn("SSO token exchange failed for provider {}: {}", registration.getRegistrationId(),
                    ex.getClass().getSimpleName());
            throw new SsoFlowException(SsoError.PROVIDER_UNAVAILABLE);
        }
        if (result == null || !(result.getPrincipal() instanceof OidcUser user)) {
            throw new SsoFlowException(SsoError.INVALID_REQUEST);
        }
        return user;
    }

    private ClientRegistration metadata(String issuer) {
        Instant now = clock.instant();
        Discovered cached = discovered.get(issuer);
        if (cached != null && cached.expiresAt().isAfter(now)) {
            return cached.registration();
        }
        try {
            ClientRegistration fresh = discovery.apply(issuer);
            discovered.put(issuer, new Discovered(fresh, now.plus(DISCOVERY_TTL)));
            return fresh;
        } catch (RuntimeException ex) {
            LOG.warn("SSO discovery failed for issuer {}: {}", issuer, ex.getClass().getSimpleName());
            throw new SsoFlowException(SsoError.PROVIDER_UNAVAILABLE);
        }
    }

    private String secret(SsoProvider provider) {
        if (provider.getClientSecretEnc() == null || provider.getClientSecretEnc().isBlank()) {
            return null;
        }
        try {
            return crypto.decrypt(provider.getClientSecretEnc());
        } catch (IllegalArgumentException ex) {
            LOG.warn("SSO client secret of provider {} cannot be decrypted (OLYMPUS_ENCRYPTION_KEY changed?)",
                    provider.getKey());
            throw new SsoFlowException(SsoError.PROVIDER_UNAVAILABLE);
        }
    }

    private static ClientRegistration discover(String issuer) {
        return ClientRegistrations.fromIssuerLocation(issuer).clientId("discovery").build();
    }

    private static AuthenticationProvider defaultExchange() {
        OidcAuthorizationCodeAuthenticationProvider provider = new OidcAuthorizationCodeAuthenticationProvider(
                new RestClientAuthorizationCodeTokenResponseClient(), new OidcUserService());
        provider.setJwtDecoderFactory(new IdTokenDecoders());
        return provider;
    }

    /**
     * {@link OidcIdTokenDecoderFactory} caches by registration id only; keying by issuer + client + JWKS too means an
     * edited provider never validates with a stale audience or key set.
     */
    static final class IdTokenDecoders implements JwtDecoderFactory<ClientRegistration> {

        private final Map<String, JwtDecoder> decoders = new ConcurrentHashMap<>();

        @Override
        public JwtDecoder createDecoder(ClientRegistration registration) {
            String key = registration.getRegistrationId() + '|' + registration.getProviderDetails().getIssuerUri() + '|'
                    + registration.getClientId() + '|' + registration.getProviderDetails().getJwkSetUri();
            return decoders.computeIfAbsent(key, ignored -> new OidcIdTokenDecoderFactory().createDecoder(registration));
        }
    }

    private record Discovered(ClientRegistration registration, Instant expiresAt) {
    }
}
