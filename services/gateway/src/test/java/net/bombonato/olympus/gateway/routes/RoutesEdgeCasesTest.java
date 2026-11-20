package net.bombonato.olympus.gateway.routes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.ConnectException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.event.RefreshRoutesEvent;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;

import reactor.core.publisher.Mono;

import net.bombonato.olympus.gateway.config.OlympusGatewayProperties;

class RoutesEdgeCasesTest {

    @Test
    void sanitizeDropsBadEntriesAndKeepsOnlyAbsolutePublicPaths() {
        List<ModuleRoute> routes = RoutesSnapshot.sanitize(Arrays.asList(
                null,
                new ModuleRoute("good", "good", "http://good:1///", List.of("/b", "rel", "/a", "/a")),
                new ModuleRoute("spaces", "spaces", "http://bad host", List.of()),
                new ModuleRoute("nohost", "nohost", "http:/path-only", List.of()),
                new ModuleRoute("good", "other", "http://dup:1", List.of()),
                new ModuleRoute("nopre", null, "http://x:1", List.of())));

        assertThat(routes).containsExactly(new ModuleRoute("good", "good", "http://good:1", List.of("/a", "/b")));
        assertThat(RoutesSnapshot.sanitize(null)).isEmpty();
    }

    @Test
    void locatorSkipsRoutesThatCannotBeBuilt() {
        RoutesSnapshot snapshot = mock(RoutesSnapshot.class);
        when(snapshot.routes()).thenReturn(List.of(
                new ModuleRoute("broken", "broken", "::not a uri::", List.of()),
                new ModuleRoute("ok", "ok", "http://ok:1/base/", List.of())));

        List<Route> routes = new ModuleRouteLocator(snapshot).getRoutes().collectList().block();

        assertThat(routes).extracting(Route::getId).containsExactly("module:ok");
        assertThat(RouteFactory.isModuleRoute(null)).isFalse();
        assertThat(RouteFactory.isModuleRoute(routes.getFirst())).isTrue();
    }

    @Test
    void pollerLogsRecoveryAfterAFailure() {
        OlympusGatewayProperties props = new OlympusGatewayProperties();
        props.setRegistryUrl("http://registry:8082");
        props.setInternalKey("k");
        AtomicInteger calls = new AtomicInteger();
        List<Object> events = new ArrayList<>();
        WebClient.Builder builder = WebClient.builder().exchangeFunction(req -> calls.getAndIncrement() == 0
                ? Mono.error(new ConnectException("refused"))
                : Mono.just(ClientResponse.create(HttpStatus.OK)
                        .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                        .body("[{\"key\":\"aa\",\"routePrefix\":\"aa\",\"baseUrl\":\"http://a:1\",\"publicPaths\":[]}]")
                        .build()));
        RegistryRoutesPoller poller = new RegistryRoutesPoller(builder, new RoutesSnapshot(), events::add, props);

        poller.poll();
        poller.poll();

        assertThat(calls.get()).isEqualTo(2);
        assertThat(events).singleElement().isInstanceOf(RefreshRoutesEvent.class);
    }
}
