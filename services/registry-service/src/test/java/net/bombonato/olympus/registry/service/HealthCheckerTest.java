package net.bombonato.olympus.registry.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServiceUnavailable;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;

import net.bombonato.olympus.registry.domain.HealthStatus;
import net.bombonato.olympus.registry.domain.ModuleRepository;

class HealthCheckerTest {

    private MockRestServiceServer server;
    private HealthChecker checker;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        checker = new HealthChecker(builder.build(), mock(ModuleRepository.class), mock(TransactionTemplate.class),
                Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC));
    }

    @Test
    void successIsUp() {
        server.expect(requestTo("http://m:8090/actuator/health")).andRespond(withSuccess());

        HealthChecker.Result r = checker.probe("http://m:8090", "/actuator/health");

        assertThat(r.status()).isEqualTo(HealthStatus.UP);
        assertThat(r.error()).isNull();
        assertThat(r.checkedAt()).isEqualTo(Instant.parse("2026-01-01T00:00:00Z"));
    }

    @Test
    void errorStatusIsDown() {
        server.expect(requestTo("http://m:8090/health")).andRespond(withServiceUnavailable());

        HealthChecker.Result r = checker.probe("http://m:8090", "/health");

        assertThat(r.status()).isEqualTo(HealthStatus.DOWN);
        assertThat(r.error()).contains("HTTP 503");
    }

    @Test
    void connectionErrorIsDown() {
        server.expect(requestTo("http://m:8090/actuator/health")).andRespond(req -> {
            throw new IOException("Connection refused");
        });

        HealthChecker.Result r = checker.probe("http://m:8090", null);

        assertThat(r.status()).isEqualTo(HealthStatus.DOWN);
        assertThat(r.error()).isEqualTo("Connection refused");
    }
}
