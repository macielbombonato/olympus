package net.bombonato.olympus.gateway.filter;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.nio.channels.UnresolvedAddressException;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeoutException;

import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ResponseStatusException;

import net.bombonato.olympus.gateway.routes.RouteFactory;

class FilterEdgeCasesTest {

    @Test
    void canonicalizeRejectsAmbiguousInput() {
        assertThat(RoutePaths.canonicalize(null)).isEqualTo("/");
        assertThat(RoutePaths.canonicalize("")).isEqualTo("/");
        assertThat(RoutePaths.canonicalize("/a/%zz")).isNull();
        assertThat(RoutePaths.canonicalize("/a/%00/b")).isNull();
        assertThat(RoutePaths.canonicalize("/a\\b")).isNull();
        assertThat(RoutePaths.canonicalize("/a/./b;jsessionid=1//c")).isEqualTo("/a/b/c");
    }

    @Test
    void originalPathWinsOverTheRewrittenOne() {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/rewritten"));
        assertThat(RoutePaths.originalRawPath(exchange)).isEqualTo("/rewritten");

        exchange.getAttributes().put(ServerWebExchangeUtils.GATEWAY_ORIGINAL_REQUEST_URL_ATTR, new LinkedHashSet<>());
        assertThat(RoutePaths.originalRawPath(exchange)).isEqualTo("/rewritten");

        exchange.getAttributes().put(ServerWebExchangeUtils.GATEWAY_ORIGINAL_REQUEST_URL_ATTR,
                new LinkedHashSet<>(Set.of(URI.create("http://gw/api/modules/x/a"))));
        assertThat(RoutePaths.originalRawPath(exchange)).isEqualTo("/api/modules/x/a");
    }

    @Test
    void downstreamPathWithoutPrefixMetadataIsTheCanonicalPath() {
        Route route = Route.async().id("static").uri("http://auth:8081").predicate(e -> true).build();
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/x//y"));
        assertThat(RoutePaths.downstreamPath(exchange, route)).isEqualTo("/api/x/y");
        assertThat(RoutePaths.publicPaths(route)).isEmpty();

        Route module = Route.async().id("module:x").uri("http://x:1").predicate(e -> true)
                .metadata(Map.of(RouteFactory.META_PREFIX, "/api/modules/x")).build();
        assertThat(RoutePaths.downstreamPath(
                MockServerWebExchange.from(MockServerHttpRequest.get("/api/modules/x")), module)).isEqualTo("/");
    }

    @Test
    void isPublicSkipsNullPatterns() {
        assertThat(RoutePaths.isPublic(Arrays.asList(null, "/ui/**"), "/ui/app.js")).isTrue();
        assertThat(RoutePaths.isPublic(Arrays.asList((String) null), "/ui/app.js")).isFalse();
    }

    @Test
    void classifyWalksTheCauseChain() {
        assertThat(ModuleUnavailableFilter.classify(new RuntimeException(new TimeoutException()))).isEqualTo(
                HttpStatus.GATEWAY_TIMEOUT);
        assertThat(ModuleUnavailableFilter.classify(new ResponseStatusException(HttpStatus.GATEWAY_TIMEOUT)))
                .isEqualTo(HttpStatus.GATEWAY_TIMEOUT);
        assertThat(ModuleUnavailableFilter.classify(new ResponseStatusException(HttpStatus.BAD_REQUEST))).isNull();
        assertThat(ModuleUnavailableFilter.classify(new java.net.NoRouteToHostException())).isEqualTo(
                HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(ModuleUnavailableFilter.classify(new UnresolvedAddressException())).isEqualTo(
                HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(ModuleUnavailableFilter.classify(new IllegalStateException("other"))).isNull();
    }

    @Test
    void bearerTokenParsing() {
        assertThat(ModuleAuthFilter.bearerToken("Bearer    ")).isNull();
        assertThat(ModuleAuthFilter.bearerToken("bearer abc")).isEqualTo("abc");
        assertThat(ModuleAuthFilter.bearerToken("Basic abc")).isNull();
        assertThat(ModuleAuthFilter.bearerToken(null)).isNull();
        assertThat(List.of(ModuleAuthFilter.bearerToken("Bearer x"))).containsExactly("x");
    }
}
