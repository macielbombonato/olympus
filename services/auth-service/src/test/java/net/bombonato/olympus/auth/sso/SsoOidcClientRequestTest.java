package net.bombonato.olympus.auth.sso;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;

import net.bombonato.olympus.auth.config.AuthProperties;
import net.bombonato.olympus.auth.domain.SsoProvider;
import net.bombonato.olympus.auth.security.CryptoService;

/** Discovery-based registration and the authorization request: redirect_uri, state, nonce and PKCE. */
class SsoOidcClientRequestTest {

    static final String REDIRECT = "https://olympus.example/api/auth/sso/google/callback";
    private final CryptoService crypto = new CryptoService(AuthProperties.DEV_ENCRYPTION_KEY);
    private final AtomicInteger discoveries = new AtomicInteger();

    static ClientRegistration metadata(ClientAuthenticationMethod method) {
        return ClientRegistration.withRegistrationId("idp")
                .clientId("discovery")
                .clientAuthenticationMethod(method)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("{baseUrl}/login/oauth2/code/{registrationId}")
                .authorizationUri("https://idp.example/authorize")
                .tokenUri("https://idp.example/token")
                .jwkSetUri("https://idp.example/jwks")
                .issuerUri("https://idp.example")
                .userNameAttributeName("sub")
                .build();
    }

    private SsoOidcClient client(Function<String, ClientRegistration> discovery) {
        return new SsoOidcClient(crypto, issuer -> {
            discoveries.incrementAndGet();
            return discovery.apply(issuer);
        }, mock(AuthenticationProvider.class), Clock.systemUTC());
    }

    private SsoProvider provider(String secret) {
        SsoProvider p = SsoTestFixture.globalProvider("google");
        p.setIssuerUri("https://idp.example");
        p.setClientId("google-client");
        p.setScopes("email,profile");
        p.setClientSecretEnc(secret == null ? null : crypto.encrypt(secret));
        return p;
    }

    @Test
    void registrationUsesDiscoveryPlusTheProviderSettings() {
        ClientRegistration reg = client(i -> metadata(ClientAuthenticationMethod.CLIENT_SECRET_BASIC))
                .registration(provider("s3cret"), REDIRECT);

        assertThat(reg.getRegistrationId()).isEqualTo("google");
        assertThat(reg.getClientId()).isEqualTo("google-client");
        assertThat(reg.getClientSecret()).isEqualTo("s3cret");
        assertThat(reg.getRedirectUri()).isEqualTo(REDIRECT);
        assertThat(reg.getScopes()).containsExactly("openid", "email", "profile");
        assertThat(reg.getClientSettings().isRequireProofKey()).isTrue();
        assertThat(reg.getProviderDetails().getJwkSetUri()).isEqualTo("https://idp.example/jwks");
    }

    @Test
    void clientAuthenticationFollowsTheStoredSecret() {
        assertThat(client(i -> metadata(ClientAuthenticationMethod.CLIENT_SECRET_POST)).registration(provider(null), REDIRECT)
                .getClientAuthenticationMethod()).isEqualTo(ClientAuthenticationMethod.NONE);
        assertThat(client(i -> metadata(ClientAuthenticationMethod.NONE)).registration(provider("s"), REDIRECT)
                .getClientAuthenticationMethod()).isEqualTo(ClientAuthenticationMethod.CLIENT_SECRET_BASIC);
        assertThat(client(i -> metadata(ClientAuthenticationMethod.CLIENT_SECRET_POST)).registration(provider("s"), REDIRECT)
                .getClientAuthenticationMethod()).isEqualTo(ClientAuthenticationMethod.CLIENT_SECRET_POST);
    }

    @Test
    void authorizationRequestCarriesRedirectUriStateNonceAndPkce() {
        SsoOidcClient client = client(i -> metadata(ClientAuthenticationMethod.CLIENT_SECRET_BASIC));
        ClientRegistration reg = client.registration(provider("s"), REDIRECT);

        OAuth2AuthorizationRequest first = client.authorizationRequest(reg, new MockHttpServletRequest());
        OAuth2AuthorizationRequest second = client.authorizationRequest(reg, new MockHttpServletRequest());

        assertThat(first.getRedirectUri()).isEqualTo(REDIRECT);
        assertThat(first.getState()).isNotBlank().isNotEqualTo(second.getState());
        assertThat(first.<String>getAttribute("nonce")).isNotBlank().isNotEqualTo(second.<String>getAttribute("nonce"));
        assertThat(first.<String>getAttribute("code_verifier")).isNotBlank();
        assertThat(first.getAdditionalParameters()).containsEntry("code_challenge_method", "S256")
                .containsKeys("code_challenge", "nonce");
        assertThat(first.getAdditionalParameters().get("nonce")).isNotEqualTo(first.getAttribute("nonce"));
        assertThat(first.getAuthorizationRequestUri()).startsWith("https://idp.example/authorize?")
                .contains("response_type=code", "client_id=google-client", "state=", "nonce=", "code_challenge=",
                        "redirect_uri=https://olympus.example/api/auth/sso/google/callback");
    }

    @Test
    void discoveryIsCachedPerIssuerAndFailuresAreNotCached() {
        SsoOidcClient ok = client(i -> metadata(ClientAuthenticationMethod.CLIENT_SECRET_BASIC));
        ok.registration(provider("s"), REDIRECT);
        ok.registration(provider("s"), REDIRECT);
        assertThat(discoveries).hasValue(1);

        SsoOidcClient down = client(i -> {
            throw new IllegalArgumentException("unreachable");
        });
        assertUnavailable(() -> down.registration(provider("s"), REDIRECT));
        assertUnavailable(() -> down.registration(provider("s"), REDIRECT));
        assertThat(discoveries).hasValue(3);
    }

    @Test
    void secretEncryptedWithAnotherKeyMakesTheProviderUnavailable() {
        SsoProvider p = provider(null);
        p.setClientSecretEnc("not-a-valid-ciphertext");

        assertUnavailable(() -> client(i -> metadata(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)).registration(p, REDIRECT));
    }

    private static void assertUnavailable(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(SsoFlowException.class,
                ex -> assertThat(ex.error()).isEqualTo(SsoError.PROVIDER_UNAVAILABLE));
    }
}
