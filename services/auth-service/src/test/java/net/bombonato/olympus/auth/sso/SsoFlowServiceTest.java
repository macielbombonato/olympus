package net.bombonato.olympus.auth.sso;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.util.List;
import java.util.Optional;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;

import net.bombonato.olympus.auth.api.TokenResponse;
import net.bombonato.olympus.auth.config.AuthProperties;
import net.bombonato.olympus.auth.config.SsoProperties;
import net.bombonato.olympus.auth.domain.RecordStatus;
import net.bombonato.olympus.auth.domain.SsoProvider;
import net.bombonato.olympus.auth.domain.Tenant;
import net.bombonato.olympus.auth.repo.SsoProviderRepository;
import net.bombonato.olympus.auth.security.CryptoService;
import net.bombonato.olympus.auth.service.AuthService;
import net.bombonato.olympus.common.web.ApiException;

/** start → callback → session, with the OIDC adapter and the login rules mocked. */
class SsoFlowServiceTest {

    private final SsoTestFixture base = new SsoTestFixture();
    private final Tenant acme = base.addTenant("acme", RecordStatus.ACTIVE);
    private final SsoProviderRepository providers = mock(SsoProviderRepository.class);
    private final SsoOidcClient oidc = mock(SsoOidcClient.class);
    private final SsoLoginService login = mock(SsoLoginService.class);
    private final AuthService auth = mock(AuthService.class);
    private final SsoCookieCodec cookies = new SsoCookieCodec(new CryptoService(AuthProperties.DEV_ENCRYPTION_KEY),
            new ObjectMapper(), Clock.systemUTC());
    private final AuthProperties props = new AuthProperties();
    private final SsoProperties ssoProps = new SsoProperties();
    private final SsoFlowService flow = new SsoFlowService(providers, base.tenantAccess, oidc, cookies, login, auth,
            new SsoUrls(props), new SsoMockSupport(ssoProps));
    private final SsoProvider google = SsoTestFixture.globalProvider("google");
    private final ClientRegistration registration = ClientRegistration
            .withClientRegistration(SsoOidcClientRequestTest.metadata(ClientAuthenticationMethod.NONE))
            .registrationId("google").build();
    private final OAuth2AuthorizationRequest authorization = OAuth2AuthorizationRequest.authorizationCode()
            .authorizationUri("https://idp.example/authorize").clientId("cid")
            .redirectUri("http://localhost:3000/api/auth/sso/google/callback").scope("openid").state("state-1")
            .attributes(a -> a.put("nonce", "n")).build();

    SsoFlowServiceTest() {
        when(providers.findByKey("google")).thenReturn(Optional.of(google));
        when(oidc.registration(eq(google), any())).thenReturn(registration);
        when(oidc.authorizationRequest(eq(registration), any())).thenReturn(authorization);
    }

    private String startCookie(String tenant) {
        return flow.start("Google", tenant, new MockHttpServletRequest()).pendingCookie();
    }

    @Test
    void startRedirectsToTheIdpAndRemembersTheTypedTenantForGlobalProviders() {
        SsoFlowService.Start start = flow.start("google", " ACME ", new MockHttpServletRequest());

        assertThat(start.authorizationUri()).isEqualTo(authorization.getAuthorizationRequestUri());
        PendingLogin pending = cookies.decodePending(start.pendingCookie()).orElseThrow();
        assertThat(pending.tenantKey()).isEqualTo("acme");
        assertThat(pending.state()).isEqualTo("state-1");
        verify(oidc).registration(google, "http://localhost:3000/api/auth/sso/google/callback");
    }

    @Test
    void tenantProviderIgnoresTheTypedTenant() {
        SsoProvider okta = SsoTestFixture.tenantProvider("okta", acme);
        when(providers.findByKey("okta")).thenReturn(Optional.of(okta));
        when(oidc.registration(eq(okta), any())).thenReturn(registration);

        String cookie = flow.start("okta", "other", new MockHttpServletRequest()).pendingCookie();

        assertThat(cookies.decodePending(cookie).orElseThrow().tenantKey()).isNull();
    }

    @Test
    void disabledUnknownOrBlockedProvidersAreUnavailable() {
        SsoProvider okta = SsoTestFixture.tenantProvider("okta", acme);
        acme.setStatus(RecordStatus.LOCKED);
        when(providers.findByKey("okta")).thenReturn(Optional.of(okta));
        SsoProvider orphan = SsoTestFixture.globalProvider("orphan");
        orphan.setGlobal(false);
        when(providers.findByKey("orphan")).thenReturn(Optional.of(orphan));

        assertError(() -> flow.usable("okta"), SsoError.PROVIDER_UNAVAILABLE);
        assertError(() -> flow.usable("orphan"), SsoError.PROVIDER_UNAVAILABLE);
        assertError(() -> flow.usable("missing"), SsoError.PROVIDER_UNAVAILABLE);
        assertError(() -> flow.usable(" "), SsoError.PROVIDER_UNAVAILABLE);
        google.setEnabled(false);
        assertError(() -> flow.usable("google"), SsoError.PROVIDER_UNAVAILABLE);
        google.setEnabled(true);
        google.setType(null);
        assertError(() -> flow.usable("google"), SsoError.PROVIDER_UNAVAILABLE);
    }

    @Test
    void callbackExchangesTheCodeAndReturnsATicketForTheSession() {
        String cookie = startCookie("acme");
        OidcIdToken idToken = OidcIdToken.withTokenValue("t").subject("sub-1").claim("email", "a@x.com").build();
        when(oidc.exchange(eq(registration), any(), eq("code"), eq("state-1")))
                .thenReturn(new DefaultOidcUser(List.of(), idToken));
        TokenResponse tokens = new TokenResponse("access", "refresh-raw", "Bearer", 900, null);
        when(login.complete(eq(google), eq(new SsoClaims("sub-1", "a@x.com", false, null)), eq("acme"), eq("ip"), eq("ua")))
                .thenReturn(tokens);
        when(auth.refresh("refresh-raw", "ip2", "ua2")).thenReturn(tokens);

        String ticket = flow.callback("google", "code", "state-1", null, cookie, "ip", "ua");

        assertThat(cookies.decodeTicket(ticket)).contains("refresh-raw");
        assertThat(flow.session(ticket, "ip2", "ua2")).isSameAs(tokens);
    }

    @Test
    void callbackRefusesAMockTokenUnlessTheDevelopmentSwitchIsOn() {
        String cookie = startCookie("acme");
        OidcIdToken idToken = OidcIdToken.withTokenValue("t").subject("sub-1").claim("email", "a@x.com")
                .claim(SsoClaims.MOCK_CLAIM, "okta").build();
        when(oidc.exchange(eq(registration), any(), eq("code"), eq("state-1")))
                .thenReturn(new DefaultOidcUser(List.of(), idToken));

        assertError(() -> flow.callback("google", "code", "state-1", null, cookie, "ip", "ua"), SsoError.NOT_ALLOWED);
        verify(login, never()).complete(any(), any(), any(), any(), any());

        ssoProps.setAllowInsecureIssuer(true);
        TokenResponse tokens = new TokenResponse("access", "refresh-raw", "Bearer", 900, null);
        when(login.complete(eq(google), eq(new SsoClaims("sub-1", "a@x.com", false, null, "okta")), eq("acme"), eq("ip"),
                eq("ua"))).thenReturn(tokens);

        assertThat(cookies.decodeTicket(flow.callback("google", "code", "state-1", null, cookie, "ip", "ua")))
                .contains("refresh-raw");
    }

    @Test
    void callbackRejectsForgedOrIncompleteResponsesBeforeAnyExchange() {
        String cookie = startCookie(null);

        assertError(() -> flow.callback("google", "code", "forged", null, cookie, "ip", "ua"), SsoError.INVALID_REQUEST);
        assertError(() -> flow.callback("google", "code", null, null, cookie, "ip", "ua"), SsoError.INVALID_REQUEST);
        assertError(() -> flow.callback("okta", "code", "state-1", null, cookie, "ip", "ua"), SsoError.INVALID_REQUEST);
        assertError(() -> flow.callback("google", " ", "state-1", null, cookie, "ip", "ua"), SsoError.INVALID_REQUEST);
        assertError(() -> flow.callback("google", "code", "state-1", null, null, "ip", "ua"), SsoError.INVALID_REQUEST);
        verify(oidc, never()).exchange(any(), any(), any(), any());
    }

    @Test
    void idpErrorsMapToCancelledOrInvalid() {
        assertError(() -> flow.callback("google", null, "s", "access_denied", null, "ip", "ua"), SsoError.CANCELLED);
        assertError(() -> flow.callback("google", null, "s", "server_error", null, "ip", "ua"), SsoError.INVALID_REQUEST);
    }

    @Test
    void sessionWithoutAValidTicketIsUnauthorized() {
        assertThatThrownBy(() -> flow.session("garbage", "ip", "ua"))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.status()).isEqualTo(HttpStatus.UNAUTHORIZED));
        verify(auth, never()).refresh(any(), any(), any());
    }

    private static void assertError(Runnable action, SsoError error) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(SsoFlowException.class, ex -> assertThat(ex.error()).isEqualTo(error));
    }
}
