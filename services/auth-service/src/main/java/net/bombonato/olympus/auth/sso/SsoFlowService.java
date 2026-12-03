package net.bombonato.olympus.auth.sso;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.stereotype.Service;

import net.bombonato.olympus.auth.api.TokenResponse;
import net.bombonato.olympus.auth.domain.SsoProvider;
import net.bombonato.olympus.auth.repo.SsoProviderRepository;
import net.bombonato.olympus.auth.service.AuthService;
import net.bombonato.olympus.auth.support.Texts;
import net.bombonato.olympus.auth.tenancy.TenantAccessService;
import net.bombonato.olympus.common.web.ApiException;

/**
 * Browser flow: {@code start} (redirect to the IdP), {@code callback} (validate, map the user, open the session) and
 * {@code session} (the SPA trades the one-shot HttpOnly ticket for its tokens, so no token ever travels in a URL).
 */
@Service
public class SsoFlowService {

    /** IdP error meaning the user cancelled or denied consent (RFC 6749 §4.1.2.1). */
    static final String ACCESS_DENIED = "access_denied";

    private final SsoProviderRepository providers;
    private final TenantAccessService tenantAccess;
    private final SsoOidcClient oidc;
    private final SsoCookieCodec cookies;
    private final SsoLoginService login;
    private final AuthService auth;
    private final SsoUrls urls;
    private final SsoMockSupport mock;

    public SsoFlowService(SsoProviderRepository providers, TenantAccessService tenantAccess, SsoOidcClient oidc,
            SsoCookieCodec cookies, SsoLoginService login, AuthService auth, SsoUrls urls, SsoMockSupport mock) {
        this.providers = providers;
        this.tenantAccess = tenantAccess;
        this.oidc = oidc;
        this.cookies = cookies;
        this.login = login;
        this.auth = auth;
        this.urls = urls;
        this.mock = mock;
    }

    /** Where to send the browser and the pending-login cookie to set. */
    public record Start(String authorizationUri, String pendingCookie) {
    }

    public Start start(String key, String tenantKey, HttpServletRequest request) {
        SsoProvider provider = usable(key);
        ClientRegistration registration = oidc.registration(provider, urls.redirectUri(provider.getKey()));
        OAuth2AuthorizationRequest authorization = oidc.authorizationRequest(registration, request);
        String tenant = provider.isGlobal() ? Texts.lower(tenantKey) : null;
        PendingLogin pending = PendingLogin.of(provider.getKey(), tenant, authorization, cookies.pendingExpiry());
        return new Start(authorization.getAuthorizationRequestUri(), cookies.encodePending(pending));
    }

    /** Validates the IdP response and returns the session-ticket cookie value. */
    public String callback(String key, String code, String state, String error, String pendingCookie, String ip,
            String userAgent) {
        if (!Texts.blank(error)) {
            throw new SsoFlowException(ACCESS_DENIED.equals(error) ? SsoError.CANCELLED : SsoError.INVALID_REQUEST);
        }
        PendingLogin pending = cookies.decodePending(pendingCookie).orElse(null);
        if (pending == null || Texts.blank(code) || !sameKey(key, pending) || !sameState(state, pending)) {
            throw new SsoFlowException(SsoError.INVALID_REQUEST);
        }
        SsoProvider provider = usable(key);
        ClientRegistration registration = oidc.registration(provider, pending.redirectUri());
        OidcUser user = oidc.exchange(registration, pending.toAuthorizationRequest(), code, state);
        SsoClaims claims = SsoClaims.from(user);
        mock.requireAllowed(provider, claims);
        TokenResponse tokens = login.complete(provider, claims, pending.tenantKey(), ip, userAgent);
        mock.announce(provider, claims);
        return cookies.encodeTicket(tokens.refreshToken());
    }

    /** Rotates the refresh token carried by the ticket (one-shot: the old token is spent). */
    public TokenResponse session(String ticketCookie, String ip, String userAgent) {
        String refreshToken = cookies.decodeTicket(ticketCookie)
                .orElseThrow(() -> ApiException.unauthorized("Invalid SSO session"));
        return auth.refresh(refreshToken, ip, userAgent);
    }

    /** Enabled, of a supported type and, when tenant-scoped, with an effectively active tenant. */
    SsoProvider usable(String key) {
        String normalized = Texts.lower(key);
        SsoProvider provider = normalized == null ? null : providers.findByKey(normalized).orElse(null);
        if (provider == null || !provider.isEnabled() || !supported(provider)) {
            throw new SsoFlowException(SsoError.PROVIDER_UNAVAILABLE);
        }
        if (!provider.isGlobal() && (provider.getTenantId() == null
                || !tenantAccess.hierarchy().isEffectivelyActive(provider.getTenantId()))) {
            throw new SsoFlowException(SsoError.PROVIDER_UNAVAILABLE);
        }
        return provider;
    }

    private static boolean supported(SsoProvider provider) {
        return switch (provider.getType()) {
            case OIDC -> true;
            case null -> false;
        };
    }

    private static boolean sameKey(String key, PendingLogin pending) {
        return pending.providerKey() != null && pending.providerKey().equals(Texts.lower(key));
    }

    private static boolean sameState(String state, PendingLogin pending) {
        return state != null && pending.state() != null && MessageDigest.isEqual(
                state.getBytes(StandardCharsets.UTF_8), pending.state().getBytes(StandardCharsets.UTF_8));
    }
}
