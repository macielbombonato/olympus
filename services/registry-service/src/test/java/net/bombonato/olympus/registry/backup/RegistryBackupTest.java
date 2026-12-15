package net.bombonato.olympus.registry.backup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withResourceNotFound;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;

import com.fasterxml.jackson.databind.ObjectMapper;

import net.bombonato.olympus.common.backup.BackupTables;
import net.bombonato.olympus.registry.backup.BackupCapabilityClient.BackupCapability;
import net.bombonato.olympus.registry.backup.InternalModulesController.InternalModule;
import net.bombonato.olympus.registry.domain.HealthStatus;
import net.bombonato.olympus.registry.domain.ModuleEntity;
import net.bombonato.olympus.registry.domain.ModuleRepository;
import net.bombonato.olympus.registry.service.HealthChecker;

class RegistryBackupTest {

    private static final String MANIFEST_URL = "http://crm:8090/.well-known/module-manifest";

    private MockRestServiceServer server;
    private BackupCapabilityClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new BackupCapabilityClient(builder.build(), new ObjectMapper());
    }

    @Test
    void capabilityDeclaredWithDefaultPaths() {
        server.expect(requestTo(MANIFEST_URL)).andRespond(withSuccess("{\"key\":\"crm\",\"capabilities\":[\"backup\"]}",
                MediaType.APPLICATION_JSON));

        BackupCapability capability = client.fetch("http://crm:8090/");

        assertThat(capability.supported()).isTrue();
        assertThat(capability.exportPath()).isEqualTo(BackupCapabilityClient.DEFAULT_EXPORT_PATH);
        assertThat(capability.importPath()).isEqualTo(BackupCapabilityClient.DEFAULT_IMPORT_PATH);
        server.verify();
    }

    @Test
    void parseVariants() {
        assertThat(client.parse("{\"backup\":{\"exportPath\":\"/internal/data/out\",\"importPath\":\"/internal/data/in\"}}"))
                .isEqualTo(new BackupCapability(true, "/internal/data/out", "/internal/data/in", null));
        assertThat(client.parse("{\"capabilities\":[\"other\"]}").reason()).contains("does not declare");
        assertThat(client.parse("not json").reason()).contains("not valid JSON");
        assertThat(client.parse("{\"backup\":{\"exportPath\":\"/api/export\"}}").reason()).contains("/internal/");
        assertThat(client.parse("{\"backup\":{\"importPath\":\"/internal/../admin\"}}").supported()).isFalse();
    }

    @Test
    void unreachableOrMissingManifestsAreUnsupported() {
        server.expect(requestTo(MANIFEST_URL)).andRespond(withResourceNotFound());
        assertThat(client.fetch("http://crm:8090").reason()).contains("unreachable");

        assertThat(client.fetch("not a url at all").supported()).isFalse();
        assertThat(BackupCapabilityClient.rootMessage(new RuntimeException("x", new IllegalStateException())))
                .isEqualTo("IllegalStateException");
    }

    @Test
    void oversizedManifestIsRejected() {
        String huge = "{\"capabilities\":[\"backup\"],\"pad\":\"" + "x".repeat(BackupCapabilityClient.MAX_MANIFEST_BYTES)
                + "\"}";
        server.expect(requestTo(MANIFEST_URL)).andRespond(withSuccess(huge, MediaType.APPLICATION_JSON));
        assertThat(client.fetch("http://crm:8090").reason()).contains("too large");
    }

    private static ModuleEntity module(String key, String baseUrl) {
        ModuleEntity m = new ModuleEntity();
        m.setId(UUID.randomUUID());
        m.setKey(key);
        m.setName(key.toUpperCase());
        m.setVersion("1.0.0");
        m.setBaseUrl(baseUrl);
        m.setEnabled(true);
        m.setHealthStatus(HealthStatus.UP);
        return m;
    }

    private static TransactionTemplate tx() {
        PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
        when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        return new TransactionTemplate(manager);
    }

    @Test
    void internalModulesListProbesCapabilitiesInParallel() {
        ModuleRepository repository = mock(ModuleRepository.class);
        BackupCapabilityClient capabilities = mock(BackupCapabilityClient.class);
        HealthChecker health = mock(HealthChecker.class);
        when(repository.findAll()).thenReturn(List.of(module("zeta", "http://zeta"), module("crm", "http://crm")));
        when(capabilities.fetch("http://crm")).thenReturn(new BackupCapability(true, "/internal/a", "/internal/b", null));
        when(capabilities.fetch("http://zeta")).thenThrow(new IllegalStateException("boom"));
        InternalModulesController controller = new InternalModulesController(repository, capabilities, health, tx());

        List<InternalModule> modules = controller.list(true);

        assertThat(modules).extracting(InternalModule::key).containsExactly("crm", "zeta");
        assertThat(modules.get(0).backup().supported()).isTrue();
        assertThat(modules.get(1).backup().reason()).isEqualTo("Manifest check failed");
        assertThat(controller.list(false)).allSatisfy(m -> assertThat(m.backup()).isNull());
        assertThat(controller.healthCheck()).hasSize(2);
        verify(health).checkAll();
    }

    @Test
    void interruptedProbeIsReportedAsUnsupported() throws Exception {
        ModuleRepository repository = mock(ModuleRepository.class);
        BackupCapabilityClient capabilities = mock(BackupCapabilityClient.class);
        when(repository.findAll()).thenReturn(List.of(module("crm", "http://crm")));
        when(capabilities.fetch("http://crm")).thenAnswer(inv -> {
            Thread.sleep(5_000);
            return null;
        });
        InternalModulesController controller = new InternalModulesController(repository, capabilities,
                mock(HealthChecker.class), tx());
        List<List<InternalModule>> result = new ArrayList<>();
        Thread caller = Thread.ofVirtual().start(() -> result.add(controller.list(true)));
        Thread.sleep(200);
        caller.interrupt();
        caller.join(10_000);

        assertThat(result).singleElement().satisfies(list -> assertThat(list.get(0).backup().reason())
                .isEqualTo("Interrupted"));
    }

    @Test
    void backupConfigReprobesHealthAfterARestore() {
        HealthChecker health = mock(HealthChecker.class);
        RegistryBackupConfig config = new RegistryBackupConfig();
        BackupTables tables = config.backupTables();

        config.registryBackupHooks(health).afterRestore();

        assertThat(tables.tables()).containsExactly("module", "module_permission", "module_deployment");
        verify(health, timeout(5_000)).checkAll();
    }
}
