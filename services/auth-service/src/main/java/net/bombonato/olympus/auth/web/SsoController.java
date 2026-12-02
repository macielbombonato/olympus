package net.bombonato.olympus.auth.web;

import java.net.URI;
import java.time.Duration;
import java.util.List;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;

import net.bombonato.olympus.auth.api.PublicSsoProvider;
import net.bombonato.olympus.auth.api.TokenResponse;
import net.bombonato.olympus.auth.security.LoginAttemptLimiter;
import net.bombonato.olympus.auth.security.LoginRateLimitedException;
import net.bombonato.olympus.auth.sso.SsoCookieCodec;
import net.bombonato.olympus.auth.sso.SsoError;
import net.bombonato.olympus.auth.sso.SsoFlowException;
import net.bombonato.olympus.auth.sso.SsoFlowService;
import net.bombonato.olympus.auth.sso.SsoProviderService;
import net.bombonato.olympus.auth.sso.SsoUrls;
import net.bombonato.olympus.auth.support.ClientAddress;

/**
 * Public SSO endpoints (public as {@code /api/auth/sso/...}). Browser steps answer with redirects: errors go back to
 * {@code /login?sso_error=<code>} without internal details. Rejected callbacks count toward the login rate limiter
 * (key {@code sso:<provider>} + client IP).
 */
@RestController
@RequestMapping("/sso")
public class SsoController {

    static final String LIMITER_PREFIX = "sso:";

    private final SsoProviderService providers;
    private final SsoFlowService flow;
    private final SsoUrls urls;
    private final LoginAttemptLimiter loginAttempts;

    public SsoController(SsoProviderService providers, SsoFlowService flow, SsoUrls urls, LoginAttemptLimiter loginAttempts) {
        this.providers = providers;
        this.flow = flow;
        this.urls = urls;
        this.loginAttempts = loginAttempts;
    }

    /** Enabled providers for the login page (globals + those of {@code ?tenant=} when it is active). */
    @GetMapping("/public/providers")
    public List<PublicSsoProvider> publicProviders(@RequestParam(required = false) String tenant) {
        return providers.publicProviders(tenant);
    }

    @GetMapping("/{key}/start")
    public ResponseEntity<Void> start(@PathVariable String key, @RequestParam(required = false) String tenant,
            HttpServletRequest http) {
        try {
            SsoFlowService.Start start = flow.start(key, tenant, http);
            return redirect(start.authorizationUri(), pendingCookie(start.pendingCookie(), SsoCookieCodec.PENDING_TTL));
        } catch (SsoFlowException ex) {
            return redirect(urls.loginError(ex.error()), pendingCookie("", Duration.ZERO));
        }
    }

    @GetMapping("/{key}/callback")
    public ResponseEntity<Void> callback(@PathVariable String key,
            @RequestParam(required = false) String code,
            @RequestParam(required = false) String state,
            @RequestParam(required = false) String error,
            @CookieValue(name = SsoCookieCodec.PENDING_COOKIE, required = false) String pending,
            HttpServletRequest http) {
        ResponseCookie clearPending = pendingCookie("", Duration.ZERO);
        String ip = ClientAddress.ip(http);
        String limiterKey = LIMITER_PREFIX + key;
        try {
            loginAttempts.checkAllowed(limiterKey, ip);
        } catch (LoginRateLimitedException ex) {
            return redirect(urls.loginError(SsoError.RATE_LIMITED), clearPending);
        }
        try {
            String ticket = flow.callback(key, code, state, error, pending, ip, ClientAddress.userAgent(http));
            loginAttempts.reset(limiterKey, ip);
            return redirect(urls.loginSuccess(), clearPending, ticketCookie(ticket, SsoCookieCodec.TICKET_TTL));
        } catch (SsoFlowException ex) {
            if (ex.error() != SsoError.CANCELLED) {
                loginAttempts.recordFailure(limiterKey, ip);
            }
            return redirect(urls.loginError(ex.error()), clearPending);
        }
    }

    /** The SPA trades the one-shot HttpOnly ticket set by the callback for its token pair (401 when missing/expired). */
    @PostMapping("/session")
    public ResponseEntity<TokenResponse> session(
            @CookieValue(name = SsoCookieCodec.TICKET_COOKIE, required = false) String ticket, HttpServletRequest http) {
        ResponseCookie clear = ticketCookie("", Duration.ZERO);
        TokenResponse tokens = flow.session(ticket, ClientAddress.ip(http), ClientAddress.userAgent(http));
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, clear.toString()).body(tokens);
    }

    /** Lax: the callback is a top-level navigation coming back from the IdP's site. */
    private ResponseCookie pendingCookie(String value, Duration maxAge) {
        return ResponseCookie.from(SsoCookieCodec.PENDING_COOKIE, value)
                .httpOnly(true).secure(urls.secureCookies()).sameSite("Lax")
                .path(urls.flowCookiePath()).maxAge(maxAge).build();
    }

    /** Strict: only read by the SPA's same-origin POST. */
    private ResponseCookie ticketCookie(String value, Duration maxAge) {
        return ResponseCookie.from(SsoCookieCodec.TICKET_COOKIE, value)
                .httpOnly(true).secure(urls.secureCookies()).sameSite("Strict")
                .path(urls.sessionCookiePath()).maxAge(maxAge).build();
    }

    private static ResponseEntity<Void> redirect(String location, ResponseCookie... cookies) {
        HttpHeaders headers = new HttpHeaders();
        headers.setLocation(URI.create(location));
        headers.setCacheControl("no-store");
        for (ResponseCookie cookie : cookies) {
            headers.add(HttpHeaders.SET_COOKIE, cookie.toString());
        }
        return new ResponseEntity<>(headers, HttpStatus.FOUND);
    }
}
