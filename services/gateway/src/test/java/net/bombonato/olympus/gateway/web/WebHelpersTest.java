package net.bombonato.olympus.gateway.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;

import reactor.core.publisher.Mono;

import net.bombonato.olympus.gateway.config.OlympusGatewayProperties;
import net.bombonato.olympus.gateway.routes.ModuleRoute;
import net.bombonato.olympus.gateway.routes.RegistryRoutesPoller;
import net.bombonato.olympus.gateway.routes.RoutesSnapshot;

class WebHelpersTest {

    @Test
    void escapeHandlesControlCharacters() {
        assertThat(Problems.escape(null)).isEmpty();
        assertThat(Problems.escape("q\"b\\n\nr\rt\t\u0002")).isEqualTo("q\\\"b\\\\n\\nr\\rt\\t\\u0002");
    }

    @Test
    void writeProducesProblemJson() {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/modules/x"));

        Problems.write(exchange, HttpStatus.SERVICE_UNAVAILABLE, "Module \"x\" down").block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(exchange.getResponse().getBodyAsString().block())
                .contains("\"detail\":\"Module \\\"x\\\" down\"")
                .contains("\"instance\":\"/api/modules/x\"");
    }

    @Test
    void internalKeyComparison() {
        assertThat(InternalKey.matches("k", "k")).isTrue();
        assertThat(InternalKey.matches("k", "x")).isFalse();
        assertThat(InternalKey.matches("k", null)).isFalse();
        assertThat(InternalKey.matches("", "")).isFalse();
        assertThat(InternalKey.matches(null, "k")).isFalse();
    }

    @Test
    void successfulRefreshReturnsTheSnapshot() {
        OlympusGatewayProperties props = new OlympusGatewayProperties();
        props.setInternalKey("k");
        RoutesSnapshot snapshot = new RoutesSnapshot();
        snapshot.update(List.of(new ModuleRoute("ex", "ex", "http://ex:1", List.of())));
        RegistryRoutesPoller poller = mock(RegistryRoutesPoller.class);
        when(poller.refresh()).thenReturn(Mono.just(true));
        GatewayRoutesController controller = new GatewayRoutesController(snapshot, poller, props);

        ResponseEntity<?> ok = controller.refresh("k").block();
        ResponseEntity<?> denied = controller.refresh("nope").block();

        assertThat(ok.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(denied.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }
}
