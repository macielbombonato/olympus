package net.bombonato.olympus.gateway.filter;

import java.util.List;
import java.util.Locale;

import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;

import net.bombonato.olympus.gateway.routes.RouteFactory;
import net.bombonato.olympus.gateway.web.InternalKey;
import net.bombonato.olympus.gateway.web.Problems;
import reactor.core.publisher.Mono;

/**
 * For every proxied route: rejects ambiguous paths (400), hides downstream {@code /internal/**} and
 * {@code /actuator/**} (404) — except a module's declared public {@code /actuator/health[/**]} — and strips any
 * client-supplied {@code X-Internal-Key} header.
 */
@Component
public class InternalPathBlockFilter implements GlobalFilter, Ordered {

    public static final int ORDER = Ordered.HIGHEST_PRECEDENCE + 10;

    public enum Decision { PASS, BAD_REQUEST, NOT_FOUND }

    @Override
    public int getOrder() {
        return ORDER;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        Route route = exchange.getAttribute(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR);
        if (route == null) {
            return chain.filter(exchange);
        }
        String downstream = RoutePaths.downstreamPath(exchange, route);
        return switch (decide(downstream, RouteFactory.isModuleRoute(route), RoutePaths.publicPaths(route))) {
            case BAD_REQUEST -> Problems.write(exchange, HttpStatus.BAD_REQUEST, "Invalid request path");
            case NOT_FOUND -> Problems.write(exchange, HttpStatus.NOT_FOUND, "Not found");
            case PASS -> chain.filter(stripInternalKey(exchange));
        };
    }

    static Decision decide(String downstreamPath, boolean moduleRoute, List<String> publicPaths) {
        if (downstreamPath == null) {
            return Decision.BAD_REQUEST;
        }
        String lower = downstreamPath.toLowerCase(Locale.ROOT);
        if (isUnder(lower, "/internal")) {
            return Decision.NOT_FOUND;
        }
        if (isUnder(lower, "/actuator")) {
            boolean health = downstreamPath.equals("/actuator/health") || downstreamPath.startsWith("/actuator/health/");
            if (moduleRoute && health && RoutePaths.isPublic(publicPaths, downstreamPath)) {
                return Decision.PASS;
            }
            return Decision.NOT_FOUND;
        }
        return Decision.PASS;
    }

    private static boolean isUnder(String path, String root) {
        return path.equals(root) || path.startsWith(root + "/");
    }

    static ServerWebExchange stripInternalKey(ServerWebExchange exchange) {
        if (!exchange.getRequest().getHeaders().containsKey(InternalKey.HEADER)) {
            return exchange;
        }
        ServerHttpRequest request = exchange.getRequest().mutate()
                .headers(h -> h.remove(InternalKey.HEADER))
                .build();
        return exchange.mutate().request(request).build();
    }
}
