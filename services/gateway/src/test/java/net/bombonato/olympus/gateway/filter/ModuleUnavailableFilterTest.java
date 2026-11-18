package net.bombonato.olympus.gateway.filter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.ConnectException;
import java.net.UnknownHostException;
import java.util.List;
import java.util.concurrent.TimeoutException;

import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ResponseStatusException;

import net.bombonato.olympus.gateway.routes.ModuleRoute;
import net.bombonato.olympus.gateway.routes.RouteFactory;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class ModuleUnavailableFilterTest {

    private static final Route MODULE = RouteFactory.moduleRoute(new ModuleRoute("example", "example",
            "http://example-module:8090", List.of("/ui/**")));
    private static final Route CORE = RouteFactory.staticRoute("core", "/api/core", "http://core-service:8083");

    private final ModuleUnavailableFilter filter = new ModuleUnavailableFilter();

    private static MockServerWebExchange exchange(String path, Route route) {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get(path));
        exchange.getAttributes().put(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR, route);
        return exchange;
    }

    private static GatewayFilterChain failing(Throwable e) {
        return ex -> Mono.error(e);
    }

    @Test
    void unknownHostOfStoppedModuleIs503ProblemWithRetryAfter() {
        MockServerWebExchange exchange = exchange("/api/modules/example/ui/", MODULE);

        filter.filter(exchange, failing(new RuntimeException(new UnknownHostException("example-module")))).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(exchange.getResponse().getHeaders().getFirst("Retry-After"))
                .isEqualTo(ModuleUnavailableFilter.RETRY_AFTER_SECONDS);
        assertThat(exchange.getResponse().getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(exchange.getResponse().getBodyAsString().block()).contains("Module 'example' is unavailable");
    }

    @Test
    void refusedConnectionIs503() {
        MockServerWebExchange exchange = exchange("/api/modules/example/tasks", MODULE);

        filter.filter(exchange, failing(new ConnectException("Connection refused"))).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    }

    @Test
    void upstreamTimeoutIs504() {
        MockServerWebExchange exchange = exchange("/api/modules/example/tasks", MODULE);

        filter.filter(exchange, failing(new ResponseStatusException(HttpStatus.GATEWAY_TIMEOUT,
                "Response took longer than timeout", new TimeoutException()))).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT);
        assertThat(exchange.getResponse().getHeaders().getFirst("Retry-After")).isNull();
    }

    @Test
    void unrelatedErrorsAreLeftToTheDefaultHandler() {
        IllegalStateException boom = new IllegalStateException("boom");
        assertThatThrownBy(() -> filter.filter(exchange("/api/modules/example/tasks", MODULE), failing(boom)).block())
                .isSameAs(boom);
    }

    @Test
    void platformRoutesAreNotTouched() {
        ConnectException refused = new ConnectException("Connection refused");
        StepVerifier.create(filter.filter(exchange("/api/core/users", CORE), failing(refused)))
                .expectErrorSatisfies(e -> assertThat(e).isSameAs(refused))
                .verify();
    }

    @Test
    void healthyModulePassesThrough() {
        MockServerWebExchange exchange = exchange("/api/modules/example/tasks", MODULE);

        filter.filter(exchange, ex -> Mono.empty()).block();

        assertThat(exchange.getResponse().getStatusCode()).isNull();
    }
}
