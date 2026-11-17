package net.bombonato.olympus.gateway.filter;

import static net.bombonato.olympus.gateway.filter.InternalPathBlockFilter.Decision.BAD_REQUEST;
import static net.bombonato.olympus.gateway.filter.InternalPathBlockFilter.Decision.NOT_FOUND;
import static net.bombonato.olympus.gateway.filter.InternalPathBlockFilter.Decision.PASS;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;

import net.bombonato.olympus.gateway.routes.ModuleRoute;
import net.bombonato.olympus.gateway.routes.RouteFactory;
import reactor.core.publisher.Mono;

class InternalPathBlockFilterTest {

    private final InternalPathBlockFilter filter = new InternalPathBlockFilter();
    private static final List<String> PUBLIC = List.of("/ui/**", "/actuator/health");

    @ParameterizedTest
    @ValueSource(strings = {"/internal", "/internal/routes", "/INTERNAL/x", "/actuator", "/actuator/env",
            "/actuator/health/liveness"})
    void blocksInternalAndActuatorPaths(String path) {
        assertThat(InternalPathBlockFilter.decide(path, true, PUBLIC)).isEqualTo(NOT_FOUND);
    }

    @Test
    void allowsModuleDeclaredPublicHealthOnly() {
        assertThat(InternalPathBlockFilter.decide("/actuator/health", true, PUBLIC)).isEqualTo(PASS);
        assertThat(InternalPathBlockFilter.decide("/actuator/health", true, List.of())).isEqualTo(NOT_FOUND);
        assertThat(InternalPathBlockFilter.decide("/actuator/health", false, PUBLIC)).isEqualTo(NOT_FOUND);
        assertThat(InternalPathBlockFilter.decide("/actuator/env", true, List.of("/actuator/**"))).isEqualTo(NOT_FOUND);
    }

    @Test
    void passesRegularPathsAndRejectsAmbiguousOnes() {
        assertThat(InternalPathBlockFilter.decide("/tasks", true, PUBLIC)).isEqualTo(PASS);
        assertThat(InternalPathBlockFilter.decide("/internals", true, PUBLIC)).isEqualTo(PASS);
        assertThat(InternalPathBlockFilter.decide(null, true, PUBLIC)).isEqualTo(BAD_REQUEST);
    }

    private static MockServerWebExchange exchange(MockServerHttpRequest.BaseBuilder<?> request, Route route) {
        MockServerWebExchange exchange = MockServerWebExchange.from(request);
        exchange.getAttributes().put(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR, route);
        return exchange;
    }

    @Test
    void returns404ForInternalPathOnStaticRoute() {
        Route core = RouteFactory.staticRoute("core", "/api/core", "http://core:8083");
        MockServerWebExchange exchange = exchange(MockServerHttpRequest.post("/api/core/internal/audit"), core);
        AtomicReference<ServerWebExchange> forwarded = new AtomicReference<>();

        filter.filter(exchange, ex -> {
            forwarded.set(ex);
            return Mono.empty();
        }).block();

        assertThat(forwarded.get()).isNull();
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(exchange.getResponse().getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(exchange.getResponse().getBodyAsString().block()).contains("\"status\":404");
    }

    @Test
    void blocksEncodedTraversalToInternal() {
        Route module = RouteFactory.moduleRoute(new ModuleRoute("ex", "ex", "http://ex:1", PUBLIC));
        MockServerWebExchange exchange = exchange(MockServerHttpRequest.get("/api/modules/ex/ui/../internal/x"), module);

        filter.filter(exchange, ex -> Mono.empty()).block();

        assertThat(exchange.getResponse().getStatusCode()).isIn(HttpStatus.BAD_REQUEST, HttpStatus.NOT_FOUND);
    }

    @Test
    void stripsClientSuppliedInternalKey() {
        Route auth = RouteFactory.staticRoute("auth", "/api/auth", "http://auth:8081");
        MockServerWebExchange exchange = exchange(MockServerHttpRequest.get("/api/auth/me")
                .header("X-Internal-Key", "stolen").header("Authorization", "Bearer t"), auth);
        AtomicReference<ServerWebExchange> forwarded = new AtomicReference<>();
        GatewayFilterChain chain = ex -> {
            forwarded.set(ex);
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        assertThat(forwarded.get().getRequest().getHeaders().containsKey("X-Internal-Key")).isFalse();
        assertThat(forwarded.get().getRequest().getHeaders().getFirst("Authorization")).isEqualTo("Bearer t");
    }

    @Test
    void ignoresRequestsWithoutRoute() {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/internal/x"));
        AtomicReference<ServerWebExchange> forwarded = new AtomicReference<>();

        filter.filter(exchange, ex -> {
            forwarded.set(ex);
            return Mono.empty();
        }).block();

        assertThat(forwarded.get()).isSameAs(exchange);
    }
}
