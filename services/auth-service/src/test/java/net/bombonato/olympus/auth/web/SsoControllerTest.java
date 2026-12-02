package net.bombonato.olympus.auth.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import net.bombonato.olympus.auth.api.PublicSsoProvider;
import net.bombonato.olympus.auth.api.TokenResponse;
import net.bombonato.olympus.auth.config.AuthProperties;
import net.bombonato.olympus.auth.security.LoginAttemptLimiter;
import net.bombonato.olympus.auth.sso.SsoError;
import net.bombonato.olympus.auth.sso.SsoFlowException;
import net.bombonato.olympus.auth.sso.SsoFlowService;
import net.bombonato.olympus.auth.sso.SsoProviderService;
import net.bombonato.olympus.auth.sso.SsoUrls;

class SsoControllerTest {

    private final SsoProviderService providers = mock(SsoProviderService.class);
    private final SsoFlowService flow = mock(SsoFlowService.class);
    private final LoginAttemptLimiter limiter = new LoginAttemptLimiter(1, Duration.ofMinutes(5));
    private final MockHttpServletRequest http = new MockHttpServletRequest();
    private final SsoController controller;

    SsoControllerTest() {
        AuthProperties props = new AuthProperties();
        props.setPublicUrl("https://olympus.example/");
        controller = new SsoController(providers, flow, new SsoUrls(props), limiter);
        http.setRemoteAddr("10.0.0.1");
    }

    private static List<String> cookies(ResponseEntity<?> response) {
        return response.getHeaders().get(HttpHeaders.SET_COOKIE);
    }

    @Test
    void publicListDelegates() {
        List<PublicSsoProvider> list = List.of(new PublicSsoProvider("google", "Google", "/api/auth/sso/google/start"));
        when(providers.publicProviders("acme")).thenReturn(list);

        assertThat(controller.publicProviders("acme")).isSameAs(list);
    }

    @Test
    void startRedirectsWithAnHttpOnlyLaxFlowCookie() {
        when(flow.start(eq("google"), eq("acme"), any())).thenReturn(new SsoFlowService.Start("https://idp/authorize?x", "sealed"));

        var response = controller.start("google", "acme", http);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        assertThat(response.getHeaders().getLocation()).hasToString("https://idp/authorize?x");
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
        assertThat(cookies(response)).singleElement().asString()
                .contains("OLYMPUS_SSO_FLOW=sealed", "Path=/api/auth/sso/", "Max-Age=600", "Secure", "HttpOnly", "SameSite=Lax");
    }

    @Test
    void startFailureGoesBackToTheLoginPage() {
        when(flow.start(eq("nope"), isNull(), any())).thenThrow(new SsoFlowException(SsoError.PROVIDER_UNAVAILABLE));

        var response = controller.start("nope", null, http);

        assertThat(response.getHeaders().getLocation())
                .hasToString("https://olympus.example/login?sso_error=provider_unavailable");
        assertThat(cookies(response)).singleElement().asString().contains("Max-Age=0");
    }

    @Test
    void callbackSuccessSetsTheStrictSessionTicketAndClearsTheFlowCookie() {
        when(flow.callback(eq("google"), eq("code"), eq("st"), isNull(), eq("sealed"), eq("10.0.0.1"), any())).thenReturn("ticket");

        var response = controller.callback("google", "code", "st", null, "sealed", http);

        assertThat(response.getHeaders().getLocation()).hasToString("https://olympus.example/login?sso=complete");
        assertThat(cookies(response)).hasSize(2);
        assertThat(cookies(response).get(0)).contains("OLYMPUS_SSO_FLOW=", "Max-Age=0");
        assertThat(cookies(response).get(1))
                .contains("OLYMPUS_SSO_SESSION=ticket", "Path=/api/auth/sso/session", "Max-Age=120", "HttpOnly", "SameSite=Strict");
    }

    @Test
    void rejectedCallbacksAreRateLimitedPerProviderAndAddress() {
        when(flow.callback(any(), any(), any(), any(), any(), any(), any())).thenThrow(new SsoFlowException(SsoError.NOT_ALLOWED));

        var first = controller.callback("google", "c", "s", null, "x", http);
        var second = controller.callback("google", "c", "s", null, "x", http);

        assertThat(first.getHeaders().getLocation()).hasToString("https://olympus.example/login?sso_error=not_allowed");
        assertThat(second.getHeaders().getLocation()).hasToString("https://olympus.example/login?sso_error=rate_limited");
        verify(flow).callback(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void cancellingAtTheIdpDoesNotCountAsAFailure() {
        when(flow.callback(any(), any(), any(), any(), any(), any(), any())).thenThrow(new SsoFlowException(SsoError.CANCELLED));

        controller.callback("google", null, null, "access_denied", null, http);
        var again = controller.callback("google", null, null, "access_denied", null, http);

        assertThat(again.getHeaders().getLocation()).hasToString("https://olympus.example/login?sso_error=cancelled");
    }

    @Test
    void sessionReturnsTheTokensAndClearsTheTicket() {
        TokenResponse tokens = new TokenResponse("a", "r", "Bearer", 900, null);
        when(flow.session(eq("ticket"), eq("10.0.0.1"), any())).thenReturn(tokens);

        var response = controller.session("ticket", http);

        assertThat(response.getBody()).isSameAs(tokens);
        assertThat(cookies(response)).singleElement().asString().contains("OLYMPUS_SSO_SESSION=", "Max-Age=0");
        verify(flow, never()).callback(any(), any(), any(), any(), any(), any(), any());
    }
}
