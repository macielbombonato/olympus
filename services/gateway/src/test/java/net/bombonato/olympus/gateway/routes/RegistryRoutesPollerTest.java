package net.bombonato.olympus.gateway.routes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.ConnectException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.event.RefreshRoutesEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;

import net.bombonato.olympus.gateway.config.OlympusGatewayProperties;
import reactor.core.publisher.Mono;

class RegistryRoutesPollerTest {

    private static final String BODY = """
            [{"key":"example","routePrefix":"example","baseUrl":"http://example:8090","publicPaths":["/ui/**"]}]
            """;

    private final List<Object> events = new ArrayList<>();
    private final ApplicationEventPublisher publisher = events::add;
    private final RoutesSnapshot snapshot = new RoutesSnapshot();
    private final AtomicReference<ClientRequest> lastRequest = new AtomicReference<>();

    private RegistryRoutesPoller poller(Mono<ClientResponse> response) {
        OlympusGatewayProperties props = new OlympusGatewayProperties();
        props.setRegistryUrl("http://registry:8082");
        props.setInternalKey("secret");
        WebClient.Builder builder = WebClient.builder().exchangeFunction(req -> {
            lastRequest.set(req);
            return response;
        });
        return new RegistryRoutesPoller(builder, snapshot, publisher, props);
    }

    private static Mono<ClientResponse> ok(String json) {
        return Mono.just(ClientResponse.create(HttpStatus.OK)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE).body(json).build());
    }

    @Test
    void fetchesRoutesWithInternalKeyAndPublishesRefreshOnChange() {
        RegistryRoutesPoller poller = poller(ok(BODY));

        assertThat(poller.refresh().block()).isTrue();

        assertThat(lastRequest.get().url().toString()).isEqualTo("http://registry:8082/internal/routes");
        assertThat(lastRequest.get().headers().getFirst("X-Internal-Key")).isEqualTo("secret");
        assertThat(snapshot.routes()).containsExactly(
                new ModuleRoute("example", "example", "http://example:8090", List.of("/ui/**")));
        assertThat(events).singleElement().isInstanceOf(RefreshRoutesEvent.class);
    }

    @Test
    void unchangedRoutesDoNotPublish() {
        RegistryRoutesPoller poller = poller(ok(BODY));
        poller.refresh().block();
        events.clear();

        assertThat(poller.refresh().block()).isFalse();
        assertThat(events).isEmpty();
    }

    @Test
    void registryDownKeepsLastGoodSnapshot() {
        poller(ok(BODY)).refresh().block();
        events.clear();
        RegistryRoutesPoller failing = poller(Mono.error(new ConnectException("Connection refused")));

        assertThatThrownBy(() -> failing.refresh().block()).hasRootCauseInstanceOf(ConnectException.class);
        failing.poll();

        assertThat(snapshot.routes()).hasSize(1);
        assertThat(events).isEmpty();
    }

    @Test
    void httpErrorKeepsLastGoodSnapshot() {
        poller(ok(BODY)).refresh().block();
        RegistryRoutesPoller forbidden = poller(Mono.just(ClientResponse.create(HttpStatus.FORBIDDEN).build()));

        forbidden.poll();

        assertThat(snapshot.routes()).hasSize(1);
    }
}
