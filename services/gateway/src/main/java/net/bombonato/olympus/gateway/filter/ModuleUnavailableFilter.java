package net.bombonato.olympus.gateway.filter;

import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.UnknownHostException;
import java.nio.channels.UnresolvedAddressException;
import java.util.concurrent.TimeoutException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;

import net.bombonato.olympus.gateway.routes.RouteFactory;
import net.bombonato.olympus.gateway.web.Problems;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.PrematureCloseException;

/**
 * Turns "module is not there" failures of {@code module:*} routes into a friendly problem response instead of a
 * generic 500: unknown host (container not running / DNS), refused or unreachable connection → 503 with
 * {@code Retry-After}; upstream timeout → 504. Each request fails on its own, so other routes are unaffected.
 */
@Component
public class ModuleUnavailableFilter implements GlobalFilter, Ordered {

    private static final Logger log = LoggerFactory.getLogger(ModuleUnavailableFilter.class);
    public static final int ORDER = ModuleAuthFilter.ORDER + 10;
    static final String RETRY_AFTER_SECONDS = "10";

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
        return chain.filter(exchange).onErrorResume(e -> {
            HttpStatus status = classify(e);
            if (status == null || exchange.getResponse().isCommitted()) {
                return Mono.error(e);
            }
            String module = String.valueOf(route.getMetadata().get(RouteFactory.META_MODULE));
            log.warn("Module {} unavailable ({}): {}", module, status.value(), rootMessage(e));
            if (status == HttpStatus.SERVICE_UNAVAILABLE) {
                exchange.getResponse().getHeaders().set("Retry-After", RETRY_AFTER_SECONDS);
            }
            String detail = status == HttpStatus.GATEWAY_TIMEOUT
                    ? "Module '" + module + "' did not respond in time"
                    : "Module '" + module + "' is unavailable (stopped, restarting or unreachable)";
            return Problems.write(exchange, status, detail);
        });
    }

    /** 503 / 504 for connectivity failures, {@code null} for anything else (left to the default handling). */
    static HttpStatus classify(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if ((t instanceof ResponseStatusException rse && rse.getStatusCode().value() == 504)
                    || t instanceof TimeoutException) {
                return HttpStatus.GATEWAY_TIMEOUT;
            }
            if (t instanceof ConnectException || t instanceof UnknownHostException
                    || t instanceof NoRouteToHostException || t instanceof UnresolvedAddressException
                    || t instanceof PrematureCloseException) {
                return HttpStatus.SERVICE_UNAVAILABLE;
            }
        }
        return null;
    }

    private static String rootMessage(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root.getClass().getSimpleName() + ": " + root.getMessage();
    }
}
