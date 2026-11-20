package net.bombonato.olympus.registry.service;

import static net.bombonato.olympus.registry.TestData.module;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.function.Consumer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import com.fasterxml.jackson.databind.ObjectMapper;

import net.bombonato.olympus.common.web.ApiException;
import net.bombonato.olympus.registry.domain.HealthStatus;
import net.bombonato.olympus.registry.domain.ModuleEntity;
import net.bombonato.olympus.registry.domain.ModuleRepository;

class HealthAndManifestEdgeCasesTest {

    private MockRestServiceServer server;
    private RestClient client;
    private final ModuleRepository repository = mock(ModuleRepository.class);
    private final TransactionTemplate tx = mock(TransactionTemplate.class);

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = builder.build();
    }

    @SuppressWarnings("unchecked")
    private void runTransactionsInline() {
        doAnswer(inv -> {
            ((Consumer<TransactionStatus>) inv.getArgument(0)).accept(null);
            return null;
        }).when(tx).executeWithoutResult(any());
    }

    @Test
    void checkAllStoresEachModuleAndSurvivesFailures() {
        HealthChecker checker = new HealthChecker(client, repository, tx);
        ModuleEntity up = module("up", true, List.of(), List.of());
        ModuleEntity broken = module("broken", true, List.of(), List.of());
        broken.setHealthPath("status");
        when(repository.findAll()).thenReturn(List.of(broken, up));
        runTransactionsInline();
        doThrow(new IllegalStateException("db down")).when(repository)
                .updateHealth(eq(broken.getId()), any(), any(), any());
        server.expect(requestTo("http://broken:8090/status")).andRespond(withSuccess());
        server.expect(requestTo("http://up:8090/actuator/health")).andRespond(withSuccess());

        checker.checkAll();

        verify(repository).updateHealth(eq(up.getId()), eq(HealthStatus.UP), any(), eq(null));
        server.verify();
    }

    @Test
    void unchangedStatusAndLongErrorsAreTruncated() {
        HealthChecker checker = new HealthChecker(client, repository, tx,
                Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC));
        ModuleEntity m = module("m", true, List.of(), List.of());
        m.setHealthStatus(HealthStatus.DOWN);
        server.expect(ExpectedCount.twice(), requestTo("http://m:8090/actuator/health")).andRespond(req -> {
            throw new IOException("x".repeat(5000));
        });

        HealthChecker.Result first = checker.checkAndStore(m);
        m.setHealthStatus(HealthStatus.UP);
        checker.checkAndStore(m);

        assertThat(first.status()).isEqualTo(HealthStatus.DOWN);
        assertThat(first.error()).hasSizeLessThanOrEqualTo(2000);
        verify(tx, times(2)).executeWithoutResult(any());
    }

    private ManifestClient manifestClient() {
        return new ManifestClient(client, new ObjectMapper());
    }

    @Test
    void emptyManifestBodyIsBadGateway() {
        server.expect(requestTo("http://m:8090/.well-known/module-manifest"))
                .andRespond(withSuccess("  ", MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> manifestClient().fetch("http://m:8090")).isInstanceOf(ApiException.class)
                .hasMessageContaining("is empty");
    }

    @Test
    void oversizedManifestIsBadGateway() {
        server.expect(requestTo("http://m:8090/.well-known/module-manifest"))
                .andRespond(withSuccess("{\"key\":\"" + "x".repeat(2_000_000) + "\"}", MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> manifestClient().fetch("http://m:8090")).isInstanceOf(ApiException.class)
                .hasMessageContaining("exceeds");
    }

    @Test
    void literalNullManifestIsRejected() {
        server.expect(requestTo("http://m:8090/.well-known/module-manifest"))
                .andRespond(withSuccess("null", MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> manifestClient().fetch("http://m:8090")).isInstanceOf(ApiException.class)
                .hasMessageContaining("must declare");
    }

    @Test
    void genericClientErrorIsBadGateway() {
        server.expect(requestTo("http://m:8090/.well-known/module-manifest")).andRespond(req -> {
            throw new RestClientException("boom");
        });
        assertThatThrownBy(() -> manifestClient().fetch("http://m:8090")).isInstanceOf(ApiException.class)
                .hasMessageContaining("Failed to fetch");
    }

    @Test
    void rootMessageFallsBackToTheExceptionType() {
        assertThat(ManifestClient.rootMessage(new RuntimeException("outer", new IllegalStateException())))
                .isEqualTo("IllegalStateException");
        assertThat(ManifestClient.rootMessage(new RuntimeException(" "))).isEqualTo("RuntimeException");
        assertThat(ManifestClient.rootMessage(new RuntimeException("top"))).isEqualTo("top");
    }
}
