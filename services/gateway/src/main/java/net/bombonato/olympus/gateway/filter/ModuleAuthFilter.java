package net.bombonato.olympus.gateway.filter;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;

import net.bombonato.olympus.gateway.routes.RouteFactory;
import net.bombonato.olympus.gateway.web.Problems;
import reactor.core.publisher.Mono;

/**
 * Edge authentication for {@code module:*} routes: requests to a module's declared public paths pass through,
 * everything else needs a valid Olympus bearer token. The Authorization header is forwarded unchanged so the
 * module re-validates it (zero trust).
 */
@Component
public class ModuleAuthFilter implements GlobalFilter, Ordered {

    private static final Logger log = LoggerFactory.getLogger(ModuleAuthFilter.class);
    public static final int ORDER = InternalPathBlockFilter.ORDER + 10;
    private static final String BEARER = "bearer ";

    private final ReactiveJwtDecoder jwtDecoder;

    public ModuleAuthFilter(ReactiveJwtDecoder jwtDecoder) {
        this.jwtDecoder = jwtDecoder;
    }

    @Override
    public int getOrder() {
        return ORDER;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        Route route = exchange.getAttribute(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR);
        if (!RouteFactory.isModuleRoute(route)) {
            return chain.filter(exchange);
        }
        String path = RoutePaths.downstreamPath(exchange, route);
        if (path == null) {
            return Problems.write(exchange, HttpStatus.BAD_REQUEST, "Invalid request path");
        }
        if (RoutePaths.isPublic(RoutePaths.publicPaths(route), path)) {
            return chain.filter(exchange);
        }
        String token = bearerToken(exchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION));
        if (token == null) {
            return unauthorized(exchange, "Authentication required");
        }
        return jwtDecoder.decode(token)
                .map(jwt -> true)
                .onErrorResume(JwtException.class, e -> {
                    log.debug("Rejected token for {}: {}", route.getId(), e.getMessage());
                    return Mono.just(false);
                })
                .defaultIfEmpty(false)
                .flatMap(valid -> valid ? chain.filter(exchange) : unauthorized(exchange, "Invalid or expired token"));
    }

    static String bearerToken(String header) {
        if (header == null || header.length() <= BEARER.length()
                || !header.regionMatches(true, 0, BEARER, 0, BEARER.length())) {
            return null;
        }
        String token = header.substring(BEARER.length()).trim();
        return token.isEmpty() ? null : token;
    }

    private static Mono<Void> unauthorized(ServerWebExchange exchange, String detail) {
        exchange.getResponse().getHeaders().set(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        return Problems.write(exchange, HttpStatus.UNAUTHORIZED, detail);
    }
}
