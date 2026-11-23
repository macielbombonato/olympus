package net.bombonato.olympus.registry.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withResourceNotFound;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.IOException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import com.fasterxml.jackson.databind.ObjectMapper;

import net.bombonato.olympus.common.web.ApiException;
import net.bombonato.olympus.registry.api.dto.Manifest;

class ManifestClientTest {

    private static final String MANIFEST = """
            {
              "key": "example", "name": "Example Tasks", "version": "1.0.0", "description": "Demo plugin",
              "routePrefix": "example", "healthPath": "/actuator/health",
              "ui": { "url": "/api/modules/example/ui/index.html", "icon": "checklist" },
              "menu": [ { "label": "Tasks", "labelKey": "menu.tasks", "path": "tasks", "icon": "list-check",
                          "permission": "EXAMPLE_TASK_READ" } ],
              "permissions": [ { "key": "EXAMPLE_TASK_READ", "description": "Read tasks" } ],
              "publicPaths": [ "/ui/**", "/.well-known/**", "/actuator/health" ],
              "i18n": { "en": { "menu": { "tasks": "Tasks" } }, "pt-BR": { "menu": { "tasks": "Tarefas" } } },
              "extra": "ignored"
            }
            """;

    private MockRestServiceServer server;
    private ManifestClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new ManifestClient(builder.build(), new ObjectMapper());
    }

    @Test
    void parsesManifest() {
        server.expect(requestTo("http://example:8090/.well-known/module-manifest"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(MANIFEST, MediaType.APPLICATION_JSON));

        Manifest m = client.fetch("http://example:8090/");

        assertThat(m.key()).isEqualTo("example");
        assertThat(m.uiUrl()).isEqualTo("/api/modules/example/ui/index.html");
        assertThat(m.uiIcon()).isEqualTo("checklist");
        assertThat(m.menu()).singleElement().satisfies(i -> assertThat(i.permission()).isEqualTo("EXAMPLE_TASK_READ"));
        assertThat(m.permissions()).singleElement().satisfies(p -> assertThat(p.key()).isEqualTo("EXAMPLE_TASK_READ"));
        assertThat(m.publicPaths()).contains("/actuator/health");
        assertThat(m.i18n()).containsKeys("en", "pt-BR");
        server.verify();
    }

    @Test
    void acceptsTheBackupCapabilityOfTheSdkManifest() {
        String body = MANIFEST.replace("\"extra\": \"ignored\"", """
                "capabilities": ["backup", "reports", null],
                "backup": { "exportPath": "/internal/olympus/backup/export", "importPath": "/internal/olympus/backup/import" }
                """);
        server.expect(requestTo("http://example:8090/.well-known/module-manifest"))
                .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));

        Manifest m = client.fetch("http://example:8090");

        assertThat(m.capabilities()).containsExactly("backup", "reports");
        assertThat(m.declaresBackup()).isTrue();
        assertThat(m.backupExportPath()).isEqualTo(Manifest.DEFAULT_BACKUP_EXPORT_PATH);
        assertThat(m.backupImportPath()).isEqualTo(Manifest.DEFAULT_BACKUP_IMPORT_PATH);
        assertThat(m.backupPathError()).isNull();
    }

    @Test
    void olderManifestsWithoutCapabilitiesStillImport() {
        server.expect(requestTo("http://example:8090/.well-known/module-manifest"))
                .andRespond(withSuccess(MANIFEST, MediaType.APPLICATION_JSON));

        Manifest m = client.fetch("http://example:8090");

        assertThat(m.capabilities()).isEmpty();
        assertThat(m.backup()).isNull();
        assertThat(m.declaresBackup()).isFalse();
        assertThat(m.backupPathError()).isNull();
    }

    @Test
    void backupPathsOutsideInternalAreRefusedOnImport() {
        String body = MANIFEST.replace("\"extra\": \"ignored\"",
                "\"capabilities\": [\"backup\"], \"backup\": { \"exportPath\": \"/api/dump\" }");
        server.expect(requestTo("http://example:8090/.well-known/module-manifest"))
                .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.fetch("http://example:8090"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.BAD_GATEWAY);
                    assertThat(e.getMessage()).contains("backup capability with invalid paths");
                });
        assertThat(Manifest.isSafeBackupPath(null)).isFalse();
        assertThat(Manifest.isSafeBackupPath("/internal/../x")).isFalse();
        assertThat(new Manifest("k", "n", null, null, null, null, null, null, null, null, null, null,
                new Manifest.Backup("/internal/a", "/internal/../b")).backupPathError()).contains("/internal/");
    }

    @Test
    void nonSuccessStatusIsBadGateway() {
        server.expect(requestTo("http://example:8090/.well-known/module-manifest")).andRespond(withResourceNotFound());

        assertThatThrownBy(() -> client.fetch("http://example:8090"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.BAD_GATEWAY);
                    assertThat(e.getMessage()).contains("HTTP 404");
                });
    }

    @Test
    void invalidJsonIsBadGateway() {
        server.expect(requestTo("http://example:8090/.well-known/module-manifest"))
                .andRespond(withSuccess("<html>nope</html>", MediaType.TEXT_HTML));

        assertThatThrownBy(() -> client.fetch("http://example:8090"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.BAD_GATEWAY);
                    assertThat(e.getMessage()).contains("not valid JSON");
                });
    }

    @Test
    void manifestWithoutKeyIsBadGateway() {
        server.expect(requestTo("http://example:8090/.well-known/module-manifest"))
                .andRespond(withSuccess("{\"name\":\"x\"}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.fetch("http://example:8090"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(HttpStatus.BAD_GATEWAY));
    }

    @Test
    void connectionFailureIsBadGateway() {
        server.expect(requestTo("http://example:8090/.well-known/module-manifest"))
                .andRespond(request -> {
                    throw new IOException("Connection refused");
                });

        assertThatThrownBy(() -> client.fetch("http://example:8090"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.BAD_GATEWAY);
                    assertThat(e.getMessage()).contains("Could not reach").contains("Connection refused");
                });
    }

    @Test
    void invalidBaseUrlIsBadRequest() {
        assertThatThrownBy(() -> client.fetch("ftp://example"))
                .isInstanceOfSatisfying(ModuleValidationException.class,
                        e -> assertThat(e.errors()).containsKey("baseUrl"));
    }
}
