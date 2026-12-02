package net.bombonato.olympus.auth.sso;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;

import org.junit.jupiter.api.Test;

import net.bombonato.olympus.auth.config.AuthProperties;
import net.bombonato.olympus.auth.security.CryptoService;

/** Small helpers: URLs derived from OLYMPUS_PUBLIC_URL, scopes, error codes and the default OIDC adapter. */
class SsoSupportTest {

    private static SsoUrls urls(String publicUrl) {
        AuthProperties props = new AuthProperties();
        props.setPublicUrl(publicUrl);
        return new SsoUrls(props);
    }

    @Test
    void urlsFollowThePublicUrlIncludingASubPath() {
        SsoUrls urls = urls("https://corp.example/olympus/");

        assertThat(urls.redirectUri("okta")).isEqualTo("https://corp.example/olympus/api/auth/sso/okta/callback");
        assertThat(urls.flowCookiePath()).isEqualTo("/olympus/api/auth/sso/");
        assertThat(urls.sessionCookiePath()).isEqualTo("/olympus/api/auth/sso/session");
        assertThat(urls.secureCookies()).isTrue();
        assertThat(urls.loginSuccess()).isEqualTo("https://corp.example/olympus/login?sso=complete");
        assertThat(urls.loginError(SsoError.EMAIL_NOT_VERIFIED))
                .isEqualTo("https://corp.example/olympus/login?sso_error=email_not_verified");
        assertThat(SsoUrls.startPath("okta")).isEqualTo("/api/auth/sso/okta/start");
    }

    @Test
    void localHttpOrMissingPublicUrlStillProducesUsableValues() {
        assertThat(urls("http://localhost:3000").secureCookies()).isFalse();
        assertThat(urls(null).flowCookiePath()).isEqualTo("/api/auth/sso/");
        assertThat(urls("http://bad host").sessionCookiePath()).isEqualTo("/api/auth/sso/session");
    }

    @Test
    void scopesAlwaysStartWithOpenidAndAreDeduplicated() {
        assertThat(SsoScopes.normalize(null)).isEqualTo("openid email profile");
        assertThat(SsoScopes.normalize("email, openid  profile,email")).isEqualTo("openid email profile");
        assertThat(SsoScopes.normalize("api")).isEqualTo("openid api");
    }

    @Test
    void errorCodesAreStableAndUnique() {
        assertThat(Arrays.stream(SsoError.values()).map(SsoError::code))
                .containsExactly("cancelled", "invalid_request", "provider_unavailable", "email_not_verified",
                        "not_allowed", "rate_limited")
                .doesNotHaveDuplicates();
        assertThat(new SsoFlowException(SsoError.NOT_ALLOWED)).hasMessage("SSO failed: not_allowed");
    }

    @Test
    void defaultAdapterReportsAnUnreachableIssuerAsUnavailable() {
        CryptoService crypto = new CryptoService(AuthProperties.DEV_ENCRYPTION_KEY);
        var provider = SsoTestFixture.globalProvider("local");
        provider.setIssuerUri("http://127.0.0.1:1/unreachable");

        assertThatThrownBy(() -> new SsoOidcClient(crypto).registration(provider, "http://localhost/cb"))
                .isInstanceOfSatisfying(SsoFlowException.class,
                        ex -> assertThat(ex.error()).isEqualTo(SsoError.PROVIDER_UNAVAILABLE));
    }
}
