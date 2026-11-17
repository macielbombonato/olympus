package net.bombonato.olympus.gateway.routes;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;

import reactor.core.publisher.Mono;

class RouteFactoryTest {

    private static boolean matches(Route route, String path) {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get(path));
        return Boolean.TRUE.equals(Mono.from(route.getPredicate().apply(exchange)).block());
    }

    private static String rewrite(Route route, String path) {
        AtomicReference<ServerWebExchange> captured = new AtomicReference<>();
        GatewayFilterChain chain = ex -> {
            captured.set(ex);
            return Mono.empty();
        };
        route.getFilters().get(0).filter(MockServerWebExchange.from(MockServerHttpRequest.get(path)), chain).block();
        return captured.get().getRequest().getURI().getRawPath();
    }

    @Test
    void moduleRouteHasIdPredicateRewriteAndMetadata() {
        Route route = RouteFactory.moduleRoute(
                new ModuleRoute("example", "tasks", "http://example-module:8090", List.of("/ui/**")));

        assertThat(route.getId()).isEqualTo("module:example");
        assertThat(route.getUri()).isEqualTo(URI.create("http://example-module:8090"));
        assertThat(route.getMetadata())
                .containsEntry(RouteFactory.META_PREFIX, "/api/modules/tasks")
                .containsEntry(RouteFactory.META_MODULE, "example")
                .containsEntry(RouteFactory.META_PUBLIC_PATHS, List.of("/ui/**"));

        assertThat(matches(route, "/api/modules/tasks/items/1")).isTrue();
        assertThat(matches(route, "/api/modules/tasks")).isTrue();
        assertThat(matches(route, "/api/modules/tasks-extra/x")).isFalse();
        assertThat(matches(route, "/api/modules/example/x")).isFalse();

        assertThat(rewrite(route, "/api/modules/tasks/items/1")).isEqualTo("/items/1");
        assertThat(rewrite(route, "/api/modules/tasks/ui/index.html")).isEqualTo("/ui/index.html");
        assertThat(rewrite(route, "/api/modules/tasks")).isEqualTo("/");
    }

    @Test
    void staticRoutesStripTheirPrefix() {
        Route auth = RouteFactory.staticRoute("auth", "/api/auth", "http://auth-service:8081");

        assertThat(auth.getId()).isEqualTo("auth");
        assertThat(auth.getUri()).isEqualTo(URI.create("http://auth-service:8081"));
        assertThat(rewrite(auth, "/api/auth/auth/login")).isEqualTo("/auth/login");
        assertThat(rewrite(auth, "/api/auth/.well-known/jwks.json")).isEqualTo("/.well-known/jwks.json");
        assertThat(matches(auth, "/api/authx/login")).isFalse();
    }

    @Test
    void baseUrlPathIsPreserved() {
        Route route = RouteFactory.moduleRoute(new ModuleRoute("ctx", "ctx", "https://host:9443/base", List.of()));

        assertThat(route.getUri()).isEqualTo(URI.create("https://host:9443"));
        assertThat(rewrite(route, "/api/modules/ctx/a/b")).isEqualTo("/base/a/b");
    }

    @Test
    void queryStringSurvivesRewrite() {
        Route route = RouteFactory.staticRoute("core", "/api/core", "http://core:8083");
        AtomicReference<ServerWebExchange> captured = new AtomicReference<>();
        route.getFilters().get(0).filter(
                MockServerWebExchange.from(MockServerHttpRequest.get("/api/core/audit?page=1&q=x")),
                ex -> {
                    captured.set(ex);
                    return Mono.empty();
                }).block();

        assertThat(captured.get().getRequest().getURI().getRawPath()).isEqualTo("/audit");
        assertThat(captured.get().getRequest().getURI().getRawQuery()).isEqualTo("page=1&q=x");
    }

    @Test
    void locatorBuildsOneRoutePerSnapshotEntry() {
        RoutesSnapshot snapshot = new RoutesSnapshot();
        snapshot.update(List.of(new ModuleRoute("b-mod", "bee", "http://b:1", null),
                new ModuleRoute("a-mod", "aye", "http://a:1", List.of("/ui/**"))));

        List<Route> routes = new ModuleRouteLocator(snapshot).getRoutes().collectList().block();

        assertThat(routes).extracting(Route::getId).containsExactly("module:a-mod", "module:b-mod");
        assertThat(routes).allSatisfy(r -> assertThat(RouteFactory.isModuleRoute(r)).isTrue());
    }
}
