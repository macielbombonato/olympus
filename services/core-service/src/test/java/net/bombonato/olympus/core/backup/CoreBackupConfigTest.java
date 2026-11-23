package net.bombonato.olympus.core.backup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.http.HttpClient;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

import net.bombonato.olympus.common.audit.AuditPublisher;
import net.bombonato.olympus.common.backup.ServiceBackupEngine;
import net.bombonato.olympus.common.config.OlympusProperties;
import net.bombonato.olympus.core.config.CoreProperties;

class CoreBackupConfigTest {

    @TempDir
    Path dir;

    @Test
    void wiresTheBackupFeature() {
        CoreBackupConfig config = new CoreBackupConfig();
        BackupProperties props = new BackupProperties();
        props.setDir(dir.resolve("backups"));
        props.setAuthUrl("http://auth:8081");
        props.setRegistryUrl("http://registry:8082");
        CoreProperties core = new CoreProperties();
        core.setFilesDir(dir.resolve("files"));
        OlympusProperties olympus = new OlympusProperties();
        olympus.setInternalKey("k");
        ObjectMapper mapper = new ObjectMapper();
        ServiceBackupEngine engine = mock(ServiceBackupEngine.class);
        when(engine.service()).thenReturn("core");

        assertThat(config.coreBackupTables().tables()).containsExactly("custom_field", "custom_field_value",
                "stored_file", "audit_event");
        HttpClient http = config.backupHttpClient(props);
        assertThat(http.followRedirects()).isEqualTo(HttpClient.Redirect.NEVER);
        assertThat(http.version()).isEqualTo(HttpClient.Version.HTTP_1_1);
        PlatformClient client = config.platformClient(http, mapper, props, olympus);
        BackupStorage storage = config.backupStorage(props, core, mapper);
        BackupJobs jobs = config.backupJobs(props);
        DownloadTickets tickets = config.downloadTickets(props);
        BackupExporter exporter = config.backupExporter(props, client, engine, storage, core, mapper);
        BackupRestorer restorer = config.backupRestorer(props, client, engine, storage, core, mapper);
        BackupService service = config.backupService(jobs, exporter, restorer, storage, client, tickets,
                mock(AuditPublisher.class), props);

        assertThat(service.busy()).isFalse();
        List<ServiceEndpoint> endpoints = CoreBackupConfig.endpoints(props, client, engine);
        assertThat(endpoints).extracting(ServiceEndpoint::name).containsExactly("auth", "registry", "core");
        assertThat(dir.resolve("backups/backups")).isDirectory();
        assertThat(config.backupStorageHealthIndicator(storage).health().getStatus().getCode()).isEqualTo("UP");
        jobs.shutdown();
    }
}
