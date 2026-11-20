package net.bombonato.olympus.gateway.filter;

import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;

import net.bombonato.olympus.gateway.config.OlympusSecurityProperties;
import reactor.core.publisher.Mono;

/**
 * Adds baseline security headers to every gateway response (proxied APIs, module UIs, actuator, errors).
 * A header the downstream already set is left untouched, so a module can publish its own CSP or framing policy.
 * {@code X-Frame-Options} defaults to {@code SAMEORIGIN} because module UIs are framed by the shell on the same origin.
 */
@Component
public class SecurityHeadersWebFilter implements WebFilter, Ordered {

    public static final int ORDER = Ordered.HIGHEST_PRECEDENCE;

    static final String X_CONTENT_TYPE_OPTIONS = "X-Content-Type-Options";
    static final String REFERRER_POLICY = "Referrer-Policy";
    static final String X_FRAME_OPTIONS = "X-Frame-Options";
    static final String PERMISSIONS_POLICY = "Permissions-Policy";
    static final String STRICT_TRANSPORT_SECURITY = "Strict-Transport-Security";

    static final String NOSNIFF = "nosniff";
    static final String REFERRER = "strict-origin-when-cross-origin";
    static final String SAMEORIGIN = "SAMEORIGIN";
    static final String PERMISSIONS = "camera=(), microphone=(), geolocation=()";
    static final String HSTS = "max-age=31536000; includeSubDomains";

    private final boolean hstsEnabled;

    public SecurityHeadersWebFilter(OlympusSecurityProperties properties) {
        this.hstsEnabled = properties.isHstsEnabled();
    }

    @Override
    public int getOrder() {
        return ORDER;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        exchange.getResponse().beforeCommit(() -> {
            apply(exchange.getResponse().getHeaders(), hstsEnabled);
            return Mono.empty();
        });
        return chain.filter(exchange);
    }

    static void apply(HttpHeaders headers, boolean hstsEnabled) {
        setIfAbsent(headers, X_CONTENT_TYPE_OPTIONS, NOSNIFF);
        setIfAbsent(headers, REFERRER_POLICY, REFERRER);
        setIfAbsent(headers, X_FRAME_OPTIONS, SAMEORIGIN);
        setIfAbsent(headers, PERMISSIONS_POLICY, PERMISSIONS);
        if (hstsEnabled) {
            setIfAbsent(headers, STRICT_TRANSPORT_SECURITY, HSTS);
        }
    }

    private static void setIfAbsent(HttpHeaders headers, String name, String value) {
        if (!headers.containsKey(name)) {
            headers.set(name, value);
        }
    }
}
