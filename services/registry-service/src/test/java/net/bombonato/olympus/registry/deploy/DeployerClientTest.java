package net.bombonato.olympus.registry.deploy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withBadRequest;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withUnauthorizedRequest;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import com.fasterxml.jackson.databind.ObjectMapper;

import net.bombonato.olympus.common.web.ApiException;
import net.bombonato.olympus.registry.config.RegistryProperties;

class DeployerClientTest {

    private static final String BASE = "http://module-deployer:8099";
    private static final String KEY = "deployer-secret-key-at-least-24-chars";

    private RegistryProperties props;
    private MockRestServiceServer server;
    private DeployerClient client;

    @BeforeEach
    void setUp() {
        props = new RegistryProperties();
        props.setDeployerUrl(BASE);
        props.setDeployerKey(KEY);
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new DeployerClient(props, builder.build(), new ObjectMapper());
    }

    @Test
    void healthAndDisabledBehaviour() {
        server.expect(requestTo(BASE + "/health"))
                .andRespond(withSuccess("{\"status\":\"UP\"}", MediaType.APPLICATION_JSON));
        assertThat(client.isEnabled()).isTrue();
        assertThat(client.isHealthy()).isTrue();

        props.setDeployerUrl("");
        assertThat(client.isEnabled()).isFalse();
        assertThat(client.isHealthy()).isFalse();
        assertThatThrownBy(() -> client.listModules())
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("not enabled");
    }

    @Test
    void sendsDedicatedDeployerKeyOnProtectedOperations() {
        server.expect(requestTo(BASE + "/modules"))
                .andExpect(header(DeployerClient.KEY_HEADER, KEY))
                .andRespond(withSuccess("[{\"slug\":\"kso\",\"present\":true,\"runtimeStatus\":\"RUNNING\"}]",
                        MediaType.APPLICATION_JSON));
        assertThat(client.listModules()).hasSize(1);
        server.verify();
        server.reset();

        server.expect(requestTo(BASE + "/modules/kso/deploy/git"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(DeployerClient.KEY_HEADER, KEY))
                .andRespond(withStatus(HttpStatus.ACCEPTED).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"jobId\":\"j1\",\"slug\":\"kso\",\"action\":\"INSTALL\",\"status\":\"RUNNING\"}"));
        assertThat(client.deployGit("kso", "https://github.com/org/kso.git", "main", "tok", "gh",
                "http://kso-module:8092").jobId()).isEqualTo("j1");
        server.verify();
        server.reset();

        server.expect(requestTo(BASE + "/modules/kso/deploy/zip?baseUrlOverride=http%3A%2F%2Fkso%3A8092"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(DeployerClient.KEY_HEADER, KEY))
                .andExpect(header(DeployerClient.GITHUB_TOKEN_HEADER, "gh"))
                .andRespond(withStatus(HttpStatus.ACCEPTED).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"jobId\":\"j2\",\"slug\":\"kso\",\"action\":\"UPDATE\",\"status\":\"RUNNING\"}"));
        assertThat(client.deployZip("kso", new byte[] { 0x50, 0x4b, 0x03, 0x04 }, "gh", "http://kso:8092").jobId())
                .isEqualTo("j2");
        server.verify();
        server.reset();

        server.expect(requestTo(BASE + "/modules/kso/start"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(DeployerClient.KEY_HEADER, KEY))
                .andRespond(withSuccess("{\"slug\":\"kso\",\"present\":true,\"runtimeStatus\":\"RUNNING\"}",
                        MediaType.APPLICATION_JSON));
        assertThat(client.start("kso").runtimeStatus()).isEqualTo("RUNNING");
        server.verify();
        server.reset();

        server.expect(requestTo(BASE + "/modules/kso/stop"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(DeployerClient.KEY_HEADER, KEY))
                .andRespond(withSuccess("{\"slug\":\"kso\",\"present\":true,\"runtimeStatus\":\"STOPPED\"}",
                        MediaType.APPLICATION_JSON));
        assertThat(client.stop("kso").runtimeStatus()).isEqualTo("STOPPED");
        server.verify();
        server.reset();

        server.expect(requestTo(BASE + "/modules/kso/logs?source=runtime&tail=100"))
                .andExpect(header(DeployerClient.KEY_HEADER, KEY))
                .andRespond(withSuccess("{\"source\":\"runtime\",\"status\":\"OK\",\"logs\":\"hello\"}",
                        MediaType.APPLICATION_JSON));
        assertThat(client.logs("kso", "runtime", 100).logs()).isEqualTo("hello");
        server.verify();
        server.reset();

        server.expect(requestTo(BASE + "/modules/kso?purgeData=true"))
                .andExpect(method(HttpMethod.DELETE))
                .andExpect(header(DeployerClient.KEY_HEADER, KEY))
                .andRespond(withSuccess("{\"uninstalled\":true}", MediaType.APPLICATION_JSON));
        client.uninstall("kso", true);

        server.verify();
    }

    @Test
    void mapsErrorStatusCodesWithoutLeakingSecrets() {
        server.expect(requestTo(BASE + "/modules/kso"))
                .andRespond(withBadRequest().contentType(MediaType.APPLICATION_JSON)
                        .body("{\"error\":\"invalid compose\"}"));
        assertThatThrownBy(() -> client.inspectModule("kso"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.getMessage()).isEqualTo("invalid compose");
                });
        server.verify();
        server.reset();

        server.expect(requestTo(BASE + "/modules/kso"))
                .andRespond(withUnauthorizedRequest());
        assertThatThrownBy(() -> client.inspectModule("kso"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.BAD_GATEWAY);
                    assertThat(e.getMessage()).contains("OLYMPUS_DEPLOYER_KEY");
                });
        server.verify();
        server.reset();

        server.expect(requestTo(BASE + "/modules/kso"))
                .andRespond(withStatus(HttpStatus.CONFLICT).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"error\":\"busy\"}"));
        assertThatThrownBy(() -> client.inspectModule("kso"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(HttpStatus.CONFLICT));
        server.verify();
        server.reset();

        server.expect(requestTo(BASE + "/modules/kso"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"error\":\"missing\"}"));
        assertThatThrownBy(() -> client.inspectModule("kso"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(HttpStatus.NOT_FOUND));
        server.verify();

        props.setDeployerKey("");
        assertThatThrownBy(() -> client.inspectModule("kso"))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.status()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }

    @Test
    void handles5xxNonJsonAndClampedLogs() {
        server.expect(requestTo(BASE + "/health"))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));
        assertThat(client.isHealthy()).isFalse();
        server.verify();
        server.reset();

        server.expect(requestTo(BASE + "/modules/kso"))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR).body("plain error"));
        assertThatThrownBy(() -> client.inspectModule("kso"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(HttpStatus.BAD_GATEWAY));
        server.verify();
        server.reset();

        server.expect(requestTo(BASE + "/modules/kso/deploy/zip"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.ACCEPTED).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"jobId\":\"j3\",\"slug\":\"kso\",\"action\":\"INSTALL\",\"status\":\"RUNNING\"}"));
        assertThat(client.deployZip("kso", new byte[] { 1 }, null, null).jobId()).isEqualTo("j3");
        server.verify();
        server.reset();

        server.expect(requestTo(BASE + "/modules/kso/logs?source=job&tail=200"))
                .andRespond(withSuccess("{\"source\":\"job\",\"status\":\"RUNNING\",\"logs\":\"ok\"}",
                        MediaType.APPLICATION_JSON));
        assertThat(client.logs("kso", "job", 200).logs()).isEqualTo("ok");
        server.verify();
    }
}
