package net.bombonato.olympus.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.availability.AvailabilityChangeEvent;
import org.springframework.boot.availability.LivenessState;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.assertj.AssertableReactiveWebApplicationContext;
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner;
import org.springframework.cloud.gateway.event.RefreshRoutesEvent;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

import net.bombonato.olympus.gateway.config.OlympusGatewayProperties;
import net.bombonato.olympus.gateway.routes.ModuleRoute;
import net.bombonato.olympus.gateway.routes.RoutesSnapshot;

/**
 * Real gateway wiring (full auto-configuration + our beans + application.yml) driven through WebTestClient. Runs
 * without SpringApplication (hence without environment post-processors) so it also works in restricted
 * environments that forbid network-interface enumeration.
 */
class GatewayWiringTest {

    @Configuration(proxyBeanMethods = false)
    // Discovery clients resolve the host's network interfaces eagerly; the gateway never uses discovery.
    @EnableAutoConfiguration(excludeName = {
            "org.springframework.cloud.client.discovery.composite.CompositeDiscoveryClientAutoConfiguration",
            "org.springframework.cloud.client.discovery.composite.reactive.ReactiveCompositeDiscoveryClientAutoConfiguration",
            "org.springframework.cloud.client.discovery.simple.SimpleDiscoveryClientAutoConfiguration",
            "org.springframework.cloud.client.discovery.simple.reactive.SimpleReactiveDiscoveryClientAutoConfiguration"})
    @EnableConfigurationProperties(OlympusGatewayProperties.class)
    @ComponentScan(basePackageClasses = GatewayApplication.class,
            excludeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE,
                    classes = GatewayApplication.class))
    static class GatewayBeans {
    }

    private final ReactiveWebApplicationContextRunner runner = new ReactiveWebApplicationContextRunner()
            .withInitializer(ctx -> {
                try {
                    new YamlPropertySourceLoader().load("application.yml", new ClassPathResource("application.yml"))
                            .forEach(ps -> ctx.getEnvironment().getPropertySources().addLast(ps));
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            })
            .withPropertyValues(
                    "olympus.registry-url=http://127.0.0.1:1",
                    "olympus.auth-url=http://127.0.0.1:1",
                    "olympus.core-url=http://127.0.0.1:1",
                    "olympus.jwks-uri=http://127.0.0.1:1/.well-known/jwks.json",
                    "olympus.internal-key=test-key")
            .withUserConfiguration(GatewayBeans.class);

    private void run(Consumer<WebTestClient> test) {
        runner.run((AssertableReactiveWebApplicationContext ctx) -> {
            assertThat(ctx).hasNotFailed();
            ctx.getBean(RoutesSnapshot.class).update(
                    List.of(new ModuleRoute("example", "example", "http://127.0.0.1:1", List.of("/ui/**"))));
            ctx.publishEvent(new RefreshRoutesEvent(this));
            // SpringApplication normally publishes these on startup.
            AvailabilityChangeEvent.publish(ctx, LivenessState.CORRECT);
            AvailabilityChangeEvent.publish(ctx, ReadinessState.ACCEPTING_TRAFFIC);
            test.accept(WebTestClient.bindToApplicationContext(ctx).configureClient()
                    .baseUrl("http://localhost:8080")
                    .responseTimeout(Duration.ofSeconds(20)).build());
        });
    }

    @Test
    void allRoutesAreRegistered() {
        runner.run(ctx -> {
            RoutesSnapshot snapshot = ctx.getBean(RoutesSnapshot.class);
            snapshot.update(List.of(new ModuleRoute("example", "example", "http://127.0.0.1:1", List.of())));
            ctx.publishEvent(new RefreshRoutesEvent(this));
            List<Route> routes = ctx.getBean("cachedCompositeRouteLocator", RouteLocator.class).getRoutes()
                    .collectList().block();
            assertThat(routes).extracting(Route::getId)
                    .contains("auth", "registry", "core", "module:example");
        });
    }

    @Test
    void gatewayRoutesEndpointRequiresInternalKey() {
        run(client -> {
            client.get().uri("/gateway/routes").exchange().expectStatus().isForbidden();
            client.get().uri("/gateway/routes").header("X-Internal-Key", "test-key").exchange()
                    .expectStatus().isOk()
                    .expectBody().jsonPath("$.routes[0].id").isEqualTo("module:example")
                    .jsonPath("$.routes[0].path").isEqualTo("/api/modules/example/**");
        });
    }

    @Test
    void refreshReportsRegistryFailureAsBadGateway() {
        run(client -> {
            client.post().uri("/gateway/routes/refresh").exchange().expectStatus().isForbidden();
            client.post().uri("/gateway/routes/refresh").header("X-Internal-Key", "test-key").exchange()
                    .expectStatus().isEqualTo(502);
        });
    }

    @Test
    void dynamicModuleRouteRequiresBearerToken() {
        run(client -> client.get().uri("/api/modules/example/tasks").exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON));
    }

    @Test
    void publicModulePathIsProxied() {
        // The upstream is down, so a proxied request surfaces as 5xx instead of the edge's 401/404.
        run(client -> client.get().uri("/api/modules/example/ui/index.html").exchange()
                .expectStatus().is5xxServerError());
    }

    @Test
    void unknownModuleIsNotFound() {
        run(client -> client.get().uri("/api/modules/nope/x").exchange().expectStatus().isNotFound());
    }

    @Test
    void internalPathsAreHiddenOnStaticRoutes() {
        run(client -> {
            client.get().uri("/api/registry/internal/routes").exchange().expectStatus().isNotFound();
            client.get().uri("/api/core/actuator/env").exchange().expectStatus().isNotFound();
        });
    }

    @Test
    void corsPreflightAllowsAuthorizationFromConfiguredOrigin() {
        run(client -> client.options().uri("/api/modules/example/tasks")
                .header(HttpHeaders.ORIGIN, "http://localhost:5173")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, HttpMethod.PATCH.name())
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "authorization,content-type")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:5173")
                .expectHeader().value(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS,
                        v -> assertThat(v.toLowerCase()).contains("authorization")));
    }

    @Test
    void corsRejectsUnknownOrigin() {
        run(client -> client.options().uri("/api/auth/auth/login")
                .header(HttpHeaders.ORIGIN, "http://evil.example")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, HttpMethod.POST.name())
                .exchange()
                .expectStatus().isForbidden());
    }

    @Test
    void actuatorHealthIsServedByTheGatewayItself() {
        run(client -> {
            client.get().uri("/actuator/health").exchange().expectStatus().isOk();
            client.get().uri("/actuator/health/liveness").exchange().expectStatus().isOk();
            client.get().uri("/actuator/env").exchange().expectStatus().isNotFound();
        });
    }
}
