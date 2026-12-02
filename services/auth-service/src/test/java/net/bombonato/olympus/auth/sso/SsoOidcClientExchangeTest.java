package net.bombonato.olympus.auth.sso;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.oauth2.client.endpoint.OAuth2AccessTokenResponseClient;
import org.springframework.security.oauth2.client.endpoint.OAuth2AuthorizationCodeGrantRequest;
import org.springframework.security.oauth2.client.oidc.authentication.OidcAuthorizationCodeAuthenticationProvider;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.endpoint.OAuth2AccessTokenResponse;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.jwt.Jwt;

import net.bombonato.olympus.auth.config.AuthProperties;
import net.bombonato.olympus.auth.security.CryptoService;

/**
 * Code exchange through Spring's real {@link OidcAuthorizationCodeAuthenticationProvider} (token endpoint and ID token
 * decoding stubbed): state, redirect URI and nonce are checked by Spring, and failures map to SSO error codes.
 */
class SsoOidcClientExchangeTest {

    private final CryptoService crypto = new CryptoService(AuthProperties.DEV_ENCRYPTION_KEY);
    private final ClientRegistration registration = ClientRegistration
            .withClientRegistration(SsoOidcClientRequestTest.metadata(ClientAuthenticationMethod.CLIENT_SECRET_BASIC))
            .registrationId("google").clientId("cid").clientSecret("s").scope("openid", "email")
            .redirectUri(SsoOidcClientRequestTest.REDIRECT).build();
    private final PendingLogin pending = new PendingLogin("google", null, "state-1", "nonce-1", "verifier",
            "https://idp.example/authorize", "cid", SsoOidcClientRequestTest.REDIRECT, List.of("openid", "email"), 0);

    private static String hash(String nonce) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(nonce.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private SsoOidcClient client(String idTokenNonce, OAuth2AccessTokenResponseClient<OAuth2AuthorizationCodeGrantRequest> tokens) {
        Instant now = Instant.now();
        Jwt idToken = Jwt.withTokenValue("id-token").header("alg", "RS256").subject("sub-1")
                .issuer("https://idp.example").audience(List.of("cid")).issuedAt(now).expiresAt(now.plusSeconds(300))
                .claim("nonce", idTokenNonce).claim("email", "alice@example.com").claim("email_verified", true)
                .claim("hd", "example.com").build();
        OidcAuthorizationCodeAuthenticationProvider spring = new OidcAuthorizationCodeAuthenticationProvider(tokens,
                request -> new DefaultOidcUser(List.of(), request.getIdToken()));
        spring.setJwtDecoderFactory(reg -> token -> idToken);
        return new SsoOidcClient(crypto, issuer -> registration, spring, Clock.systemUTC());
    }

    private static OAuth2AccessTokenResponseClient<OAuth2AuthorizationCodeGrantRequest> tokenEndpoint() {
        return grant -> OAuth2AccessTokenResponse.withToken("access").tokenType(OAuth2AccessToken.TokenType.BEARER)
                .expiresIn(300).scopes(Set.of("openid", "email")).additionalParameters(Map.of("id_token", "id-token"))
                .build();
    }

    @Test
    void validCodeYieldsTheVerifiedClaims() {
        var user = client(hash("nonce-1"), tokenEndpoint())
                .exchange(registration, pending.toAuthorizationRequest(), "code", "state-1");

        assertThat(SsoClaims.from(user)).isEqualTo(new SsoClaims("sub-1", "alice@example.com", true, "example.com"));
    }

    @Test
    void nonceMismatchIsRejectedBySpring() {
        assertError(() -> client(hash("another"), tokenEndpoint())
                .exchange(registration, pending.toAuthorizationRequest(), "code", "state-1"), SsoError.INVALID_REQUEST);
    }

    @Test
    void stateMismatchIsRejectedBySpring() {
        assertError(() -> client(hash("nonce-1"), tokenEndpoint())
                .exchange(registration, pending.toAuthorizationRequest(), "code", "forged"), SsoError.INVALID_REQUEST);
    }

    @Test
    void unreachableTokenEndpointMakesTheProviderUnavailable() {
        assertError(() -> client(hash("nonce-1"), grant -> {
            throw new IllegalStateException("connection refused");
        }).exchange(registration, pending.toAuthorizationRequest(), "code", "state-1"), SsoError.PROVIDER_UNAVAILABLE);
    }

    @Test
    void providerWithoutAnOidcPrincipalIsInvalid() {
        AuthenticationProvider nothing = mock(AuthenticationProvider.class);
        when(nothing.authenticate(any())).thenReturn(null);
        SsoOidcClient client = new SsoOidcClient(crypto, issuer -> registration, nothing, Clock.systemUTC());

        assertError(() -> client.exchange(registration, pending.toAuthorizationRequest(), "code", "state-1"),
                SsoError.INVALID_REQUEST);
    }

    @Test
    void idTokenDecodersAreCachedPerIssuerClientAndKeySet() {
        SsoOidcClient.IdTokenDecoders decoders = new SsoOidcClient.IdTokenDecoders();
        ClientRegistration otherClient = ClientRegistration.withClientRegistration(registration).clientId("other").build();

        assertThat(decoders.createDecoder(registration)).isSameAs(decoders.createDecoder(registration))
                .isNotSameAs(decoders.createDecoder(otherClient));
    }

    private static void assertError(Runnable action, SsoError error) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(SsoFlowException.class, ex -> assertThat(ex.error()).isEqualTo(error));
    }
}
