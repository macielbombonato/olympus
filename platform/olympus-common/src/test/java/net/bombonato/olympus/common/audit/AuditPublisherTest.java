package net.bombonato.olympus.common.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import net.bombonato.olympus.common.config.OlympusProperties;
import net.bombonato.olympus.common.security.InternalKeyFilter;
import net.bombonato.olympus.common.security.OlympusAuthentication;
import net.bombonato.olympus.common.security.OlympusPrincipal;

class AuditPublisherTest {

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static AuditEvent event() {
        return new AuditEvent("auth", "user", "1", "CREATE", "default", null, "system", null, Instant.now());
    }

    @Test
    void recordWithoutPrincipalAttributesToSystem() {
        List<AuditEvent> sink = new ArrayList<>();
        AuditPublisher publisher = sink::add;

        publisher.record("auth", "user", null, "DELETE", "gone");

        AuditEvent e = sink.getFirst();
        assertThat(e.actorUsername()).isEqualTo("system");
        assertThat(e.actorId()).isNull();
        assertThat(e.tenantKey()).isNull();
        assertThat(e.entityId()).isNull();
        assertThat(e.details()).isEqualTo("gone");
    }

    @Test
    void recordUsesCurrentPrincipal() {
        UUID userId = UUID.randomUUID();
        OlympusPrincipal p = new OlympusPrincipal(userId, "alice", "Alice", "a@x", "acme", UUID.randomUUID(), false,
                Set.of(), List.of(), "en");
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject(userId.toString()).build();
        SecurityContextHolder.getContext().setAuthentication(new OlympusAuthentication(p, jwt, List.of()));
        List<AuditEvent> sink = new ArrayList<>();
        AuditPublisher publisher = sink::add;

        publisher.record("auth", "user", 42, "UPDATE", null);

        AuditEvent e = sink.getFirst();
        assertThat(e.actorUsername()).isEqualTo("alice");
        assertThat(e.actorId()).isEqualTo(userId.toString());
        assertThat(e.tenantKey()).isEqualTo("acme");
        assertThat(e.entityId()).isEqualTo("42");
    }

    private static OlympusProperties props(boolean enabled) {
        OlympusProperties props = new OlympusProperties();
        props.setCoreUrl("http://core");
        props.setInternalKey("k");
        props.setAuditEnabled(enabled);
        return props;
    }

    @Test
    void httpPublisherPostsToCoreWithInternalKey() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://core/internal/audit"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(InternalKeyFilter.HEADER, "k"))
                .andExpect(jsonPath("$.action").value("CREATE"))
                .andRespond(withSuccess());
        HttpAuditPublisher publisher = new HttpAuditPublisher(builder, props(true));

        publisher.publish(event());

        server.verify(Duration.ofSeconds(5));
        publisher.destroy();
    }

    @Test
    void httpPublisherSwallowsDeliveryFailures() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://core/internal/audit")).andRespond(withServerError());
        HttpAuditPublisher publisher = new HttpAuditPublisher(builder, props(true));

        publisher.publish(event());

        server.verify(Duration.ofSeconds(5));
        publisher.destroy();
    }

    @Test
    void httpPublisherDoesNothingWhenDisabled() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        HttpAuditPublisher publisher = new HttpAuditPublisher(builder, props(false));

        publisher.publish(event());

        server.verify();
        publisher.destroy();
    }
}
