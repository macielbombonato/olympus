package net.bombonato.olympus.core.backup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.ConnectException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

import net.bombonato.olympus.common.backup.BackupErrorCode;
import net.bombonato.olympus.common.backup.BackupException;
import net.bombonato.olympus.common.security.InternalKeyFilter;
import net.bombonato.olympus.core.backup.PlatformClient.Capability;
import net.bombonato.olympus.core.backup.PlatformClient.RegistryModule;

class PlatformClientTest {

    @TempDir
    Path dir;

    private final HttpClient http = mock(HttpClient.class);
    private final List<HttpRequest> requests = new ArrayList<>();
    private final Map<String, Object[]> routes = new LinkedHashMap<>();
    private PlatformClient client;

    static final RegistryModule CRM = new RegistryModule("crm", "CRM", "1.0", "http://crm:8090/", true, "UP", null,
            new Capability(true, "/internal/olympus/backup/export", "/internal/olympus/backup/import", null));

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() throws Exception {
        BackupProperties props = new BackupProperties();
        props.setAuthUrl("http://auth:8081");
        props.setRegistryUrl("http://registry:8082/");
        props.setGatewayUrl("http://gateway:8080");
        client = new PlatformClient(http, new ObjectMapper(), props, "internal-secret");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenAnswer(inv -> {
            HttpRequest request = inv.getArgument(0);
            requests.add(request);
            String key = request.method() + " " + request.uri();
            Object[] route = routes.get(key);
            if (route == null) {
                throw new ConnectException("no route " + key);
            }
            return response((Integer) route[0], (String) route[1]);
        });
    }

    private void route(String method, String uri, int status, String body) {
        routes.put(method + " " + uri, new Object[] {status, body});
    }

    @SuppressWarnings("unchecked")
    private static HttpResponse<Object> response(int status, String body) {
        HttpResponse<Object> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        when(response.body()).thenReturn(new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)));
        return response;
    }

    private HttpRequest last() {
        return requests.get(requests.size() - 1);
    }

    @Test
    void platformCallsCarryTheInternalKey() throws IOException {
        route("GET", "http://auth:8081/internal/backup/info", 200,
                "{\"service\":\"auth\",\"schemaVersion\":\"3\",\"tables\":[\"tenant\"]}");
        route("GET", "http://auth:8081/internal/backup/export", 200, "{\"type\":\"end\"}\n");
        route("POST", "http://auth:8081/internal/backup/import?dryRun=true", 200,
                "{\"service\":\"auth\",\"applied\":false,\"rows\":3,\"tables\":[],\"warnings\":[]}");

        assertThat(client.serviceInfo("auth", "http://auth:8081").schemaVersion()).isEqualTo("3");
        assertThat(last().headers().firstValue(InternalKeyFilter.HEADER)).contains("internal-secret");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        client.exportService("auth", "http://auth:8081", out);
        assertThat(out.toString(StandardCharsets.UTF_8)).isEqualTo("{\"type\":\"end\"}\n");
        Path dump = Files.writeString(dir.resolve("auth.ndjson"), "x");
        assertThat(client.importService("auth", "http://auth:8081", dump, true).rows()).isEqualTo(3);
        assertThat(last().headers().firstValue("Content-Type")).contains(PlatformClient.NDJSON);
    }

    @Test
    void registryModulesAndHealth() {
        String modules = "[{\"key\":\"crm\",\"name\":\"CRM\",\"version\":\"1.0\",\"baseUrl\":\"http://crm\",\"enabled\":true,"
                + "\"healthStatus\":\"UP\",\"backup\":{\"supported\":true,\"exportPath\":\"/internal/e\","
                + "\"importPath\":\"/internal/i\"}},{\"key\":\"old\",\"enabled\":false,\"healthStatus\":\"DOWN\"}]";
        route("GET", "http://registry:8082/internal/modules?withBackup=true", 200, modules);
        route("POST", "http://registry:8082/internal/modules/health-check", 200, "[]");

        List<RegistryModule> list = client.modules();

        assertThat(list).hasSize(2);
        assertThat(list.get(0).backupSupported()).isTrue();
        assertThat(list.get(1).backupSupported()).isFalse();
        assertThat(client.healthCheck()).isEmpty();
    }

    @Test
    void moduleCallsUseTheServiceTokenNotTheInternalKey() throws IOException {
        route("POST", "http://auth:8081/internal/service-tokens", 200, "{\"token\":\"svc.jwt\",\"expiresAt\":\"x\"}");
        route("GET", "http://crm:8090/internal/olympus/backup/export", 200, "module-bytes");
        route("POST", "http://crm:8090/internal/olympus/backup/import?dryRun=false", 200, "{\"rows\":1}");

        String token = client.serviceToken("crm", "backup:export");
        assertThat(token).isEqualTo("svc.jwt");
        Path target = dir.resolve("crm.bin");
        assertThat(client.exportModule(CRM, token, target, 100)).isEqualTo(12);
        assertThat(last().headers().firstValue("Authorization")).contains("Bearer svc.jwt");
        assertThat(last().headers().firstValue(InternalKeyFilter.HEADER)).isEmpty();
        assertThat(Files.readString(target)).isEqualTo("module-bytes");
        assertThat(client.importModule(CRM, token, target, false).path("rows").asInt()).isEqualTo(1);

        assertThatThrownBy(() -> client.exportModule(CRM, token, target, 5))
                .isInstanceOfSatisfying(BackupException.class, ex -> assertThat(ex.code()).isEqualTo(BackupErrorCode.TOO_LARGE));
    }

    @Test
    void emptyServiceTokenIsAnError() {
        route("POST", "http://auth:8081/internal/service-tokens", 200, "{}");
        assertThatThrownBy(() -> client.serviceToken("crm", "backup:export"))
                .isInstanceOfSatisfying(BackupException.class,
                        ex -> assertThat(ex.code()).isEqualTo(BackupErrorCode.SERVICE_UNAVAILABLE));
    }

    @Test
    void errorsAreMappedFromProblemDocuments() {
        route("POST", "http://auth:8081/internal/backup/import?dryRun=true", 422,
                "{\"detail\":\"too new\",\"code\":\"SCHEMA_TOO_NEW\"}");
        route("GET", "http://auth:8081/internal/backup/info", 500, "<html>oops</html>");
        route("GET", "http://registry:8082/internal/modules?withBackup=true", 503, "{\"code\":\"WHATEVER\"}");

        Path dump = dir.resolve("missing.ndjson");
        assertThatThrownBy(() -> client.importService("auth", "http://auth:8081", dump, true))
                .isInstanceOfSatisfying(BackupException.class,
                        ex -> assertThat(ex.code()).isEqualTo(BackupErrorCode.INTERNAL));
        assertThatThrownBy(() -> client.serviceInfo("auth", "http://auth:8081"))
                .isInstanceOfSatisfying(BackupException.class, ex -> {
                    assertThat(ex.code()).isEqualTo(BackupErrorCode.SERVICE_UNAVAILABLE);
                    assertThat(ex.getMessage()).isEqualTo("auth: HTTP 500");
                });
        assertThatThrownBy(client::modules).isInstanceOfSatisfying(BackupException.class,
                ex -> assertThat(ex.code()).isEqualTo(BackupErrorCode.SERVICE_UNAVAILABLE));
        assertThatThrownBy(client::healthCheck).isInstanceOfSatisfying(BackupException.class,
                ex -> assertThat(ex.getMessage()).contains("unreachable"));
        assertThat(PlatformClient.parseCode(null, BackupErrorCode.CORRUPTED)).isEqualTo(BackupErrorCode.CORRUPTED);
        assertThat(PlatformClient.parseCode("SCHEMA_TOO_NEW", BackupErrorCode.CORRUPTED))
                .isEqualTo(BackupErrorCode.SCHEMA_TOO_NEW);
    }

    @Test
    void problemCodesReachTheCaller() throws IOException {
        route("POST", "http://auth:8081/internal/backup/import?dryRun=true", 422,
                "{\"detail\":\"too new\",\"code\":\"SCHEMA_TOO_NEW\"}");
        route("GET", "http://auth:8081/internal/backup/info", 200, "not json");
        Path dump = Files.writeString(dir.resolve("auth.ndjson"), "x");

        assertThatThrownBy(() -> client.importService("auth", "http://auth:8081", dump, true))
                .isInstanceOfSatisfying(BackupException.class, ex -> {
                    assertThat(ex.code()).isEqualTo(BackupErrorCode.SCHEMA_TOO_NEW);
                    assertThat(ex.getMessage()).isEqualTo("auth: too new");
                });
        assertThatThrownBy(() -> client.serviceInfo("auth", "http://auth:8081"))
                .isInstanceOfSatisfying(BackupException.class, ex -> assertThat(ex.getMessage()).contains("unreadable"));
    }

    @Test
    void gatewayRefreshReportsSuccessOrFailure() {
        assertThat(client.refreshGatewayRoutes()).isFalse();
        route("POST", "http://gateway:8080/gateway/routes/refresh", 200, "{}");
        assertThat(client.refreshGatewayRoutes()).isTrue();
        assertThat(last().headers().firstValue(InternalKeyFilter.HEADER)).contains("internal-secret");
        route("POST", "http://gateway:8080/gateway/routes/refresh", 403, "{}");
        assertThat(client.refreshGatewayRoutes()).isFalse();
    }

    @Test
    @SuppressWarnings("unchecked")
    void interruptionIsPreserved() throws Exception {
        doThrow(new InterruptedException()).when(http).send(any(HttpRequest.class),
                any(HttpResponse.BodyHandler.class));
        assertThatThrownBy(client::modules).isInstanceOfSatisfying(BackupException.class,
                ex -> assertThat(ex.code()).isEqualTo(BackupErrorCode.INTERNAL));
        assertThat(Thread.interrupted()).isTrue();
    }

    @Test
    void uriJoinsWithoutDoubleSlashes() {
        assertThat(PlatformClient.uri("http://a/", "/x").toString()).isEqualTo("http://a/x");
        assertThat(PlatformClient.uri("http://a", "/x").toString()).isEqualTo("http://a/x");
    }
}
