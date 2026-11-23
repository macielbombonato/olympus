package net.bombonato.olympus.core.backup;

import java.net.http.HttpClient;
import java.time.Clock;
import java.util.List;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

import com.fasterxml.jackson.databind.ObjectMapper;

import net.bombonato.olympus.common.audit.AuditPublisher;
import net.bombonato.olympus.common.backup.BackupTables;
import net.bombonato.olympus.common.backup.ServiceBackupEngine;
import net.bombonato.olympus.common.config.OlympusProperties;
import net.bombonato.olympus.core.config.CoreProperties;

/**
 * Platform backup orchestration. core-service owns the archives; olympus_core takes part like the other services
 * (in-process). Tables are listed parents first; nothing session-like lives in olympus_core.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(BackupProperties.class)
public class CoreBackupConfig {

    public static final String SERVICE = "core";

    private final Clock clock = Clock.systemUTC();

    @Bean
    public BackupTables coreBackupTables() {
        return BackupTables.of(SERVICE, "custom_field", "custom_field_value", "stored_file", "audit_event");
    }

    @Bean
    public HttpClient backupHttpClient(BackupProperties props) {
        return HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(props.getConnectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    @Bean
    public PlatformClient platformClient(HttpClient backupHttpClient, ObjectMapper mapper, BackupProperties props,
            OlympusProperties olympus) {
        return new PlatformClient(backupHttpClient, mapper, props, olympus.getInternalKey());
    }

    @Bean
    public BackupStorage backupStorage(BackupProperties props, CoreProperties core, ObjectMapper mapper) {
        return new BackupStorage(props.getDir(), core.getFilesDir(), mapper, clock);
    }

    @Bean
    public BackupStorageHealthIndicator backupStorageHealthIndicator(BackupStorage storage) {
        return new BackupStorageHealthIndicator(storage);
    }

    @Bean
    public BackupJobs backupJobs(BackupProperties props) {
        return new BackupJobs(clock, props.getJobsPerHour());
    }

    @Bean
    public DownloadTickets downloadTickets(BackupProperties props) {
        return new DownloadTickets(clock, props.getTicketTtl());
    }

    static List<ServiceEndpoint> endpoints(BackupProperties props, PlatformClient client, ServiceBackupEngine core) {
        return List.of(ServiceEndpoint.remote("auth", props.getAuthUrl(), client),
                ServiceEndpoint.remote("registry", props.getRegistryUrl(), client),
                ServiceEndpoint.local(core));
    }

    @Bean
    public BackupExporter backupExporter(BackupProperties props, PlatformClient client, ServiceBackupEngine engine,
            BackupStorage storage, CoreProperties core, ObjectMapper mapper) {
        return new BackupExporter(endpoints(props, client, engine), client, storage, props, core.getFilesDir(), mapper,
                clock);
    }

    @Bean
    public BackupRestorer backupRestorer(BackupProperties props, PlatformClient client, ServiceBackupEngine engine,
            BackupStorage storage, CoreProperties core, ObjectMapper mapper) {
        return new BackupRestorer(endpoints(props, client, engine), client, storage, props, core.getFilesDir(),
                mapper);
    }

    @Bean
    public BackupService backupService(BackupJobs jobs, BackupExporter exporter, BackupRestorer restorer,
            BackupStorage storage, PlatformClient client, DownloadTickets tickets, AuditPublisher audit,
            BackupProperties props) {
        return new BackupService(jobs, exporter, restorer, storage, client, tickets, audit, props, clock);
    }
}
