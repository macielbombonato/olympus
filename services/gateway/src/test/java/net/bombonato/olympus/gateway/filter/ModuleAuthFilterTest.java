package net.bombonato.olympus.gateway.filter;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.web.server.ServerWebExchange;

import net.bombonato.olympus.gateway.routes.ModuleRoute;
import net.bombonato.olympus.gateway.routes.RouteFactory;
import reactor.core.publisher.Mono;

class ModuleAuthFilterTest {

    private static final Route MODULE = RouteFactory.moduleRoute(new ModuleRoute("example", "example",
            "http://example:8090", List.of("/ui/**", "/.well-known/**", "/actuator/health")));

    private static final ReactiveJwtDecoder DECODER = token -> "good".equals(token)
            ? Mono.just(Jwt.withTokenValue(token).header("alg", "RS256").subject("u").issuer("olympus")
                    .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build())
            : Mono.error(new BadJwtException("bad signature"));

    private final ModuleAuthFilter filter = new ModuleAuthFilter(DECODER);
    private final AtomicReference<ServerWebExchange> forwarded = new AtomicReference<>();
    private final GatewayFilterChain chain = ex -> {
        forwarded.set(ex);
        return Mono.empty();
    };

    private static MockServerWebExchange exchange(MockServerHttpRequest.BaseBuilder<?> request, Route route) {
        MockServerWebExchange exchange = MockServerWebExchange.from(request);
        exchange.getAttributes().put(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR, route);
        return exchange;
    }

    @Test
    void publicPathPassesWithoutToken() {
        filter.filter(exchange(MockServerHttpRequest.get("/api/modules/example/ui/index.html"), MODULE), chain).block();
        assertThat(forwarded.get()).isNotNull();
    }

    @Test
    void manifestIsPublic() {
        filter.filter(exchange(MockServerHttpRequest.get("/api/modules/example/.well-known/module-manifest"), MODULE),
                chain).block();
        assertThat(forwarded.get()).isNotNull();
    }

    @Test
    void protectedPathWithoutTokenIs401Problem() {
        MockServerWebExchange exchange = exchange(MockServerHttpRequest.get("/api/modules/example/tasks"), MODULE);

        filter.filter(exchange, chain).block();

        assertThat(forwarded.get()).isNull();
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(exchange.getResponse().getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(exchange.getResponse().getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE)).isEqualTo("Bearer");
        assertThat(exchange.getResponse().getBodyAsString().block()).contains("\"status\":401");
    }

    @Test
    void invalidTokenIs401() {
        MockServerWebExchange exchange = exchange(MockServerHttpRequest.get("/api/modules/example/tasks")
                .header(HttpHeaders.AUTHORIZATION, "Bearer forged"), MODULE);

        filter.filter(exchange, chain).block();

        assertThat(forwarded.get()).isNull();
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void validTokenPassesAndAuthorizationIsForwardedUnchanged() {
        filter.filter(exchange(MockServerHttpRequest.get("/api/modules/example/tasks")
                .header(HttpHeaders.AUTHORIZATION, "Bearer good"), MODULE), chain).block();

        assertThat(forwarded.get()).isNotNull();
        assertThat(forwarded.get().getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION))
                .isEqualTo("Bearer good");
    }

    @Test
    void nonBearerSchemeIs401() {
        MockServerWebExchange exchange = exchange(MockServerHttpRequest.get("/api/modules/example/tasks")
                .header(HttpHeaders.AUTHORIZATION, "Basic Zm9vOmJhcg=="), MODULE);

        filter.filter(exchange, chain).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void traversalOutOfPublicPathIsRejected() {
        MockServerWebExchange exchange = exchange(
                MockServerHttpRequest.get("/api/modules/example/ui/../tasks"), MODULE);

        filter.filter(exchange, chain).block();

        assertThat(forwarded.get()).isNull();
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void staticRoutesAreNotAuthenticatedAtTheEdge() {
        Route auth = RouteFactory.staticRoute("auth", "/api/auth", "http://auth:8081");
        filter.filter(exchange(MockServerHttpRequest.post("/api/auth/auth/login"), auth), chain).block();
        assertThat(forwarded.get()).isNotNull();
    }

    @Test
    void parsesBearerTokens() {
        assertThat(ModuleAuthFilter.bearerToken("Bearer abc")).isEqualTo("abc");
        assertThat(ModuleAuthFilter.bearerToken("bearer abc ")).isEqualTo("abc");
        assertThat(ModuleAuthFilter.bearerToken("Bearer ")).isNull();
        assertThat(ModuleAuthFilter.bearerToken("Token abc")).isNull();
        assertThat(ModuleAuthFilter.bearerToken(null)).isNull();
    }
}
