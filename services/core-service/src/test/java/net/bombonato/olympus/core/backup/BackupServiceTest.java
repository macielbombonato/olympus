package net.bombonato.olympus.core.backup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.util.unit.DataSize;

import net.bombonato.olympus.common.audit.AuditEvent;
import net.bombonato.olympus.common.audit.AuditPublisher;
import net.bombonato.olympus.common.backup.BackupErrorCode;
import net.bombonato.olympus.common.backup.BackupException;
import net.bombonato.olympus.common.security.OlympusPrincipal;
import net.bombonato.olympus.common.web.ApiException;
import net.bombonato.olympus.core.TestPrincipals;
import net.bombonato.olympus.core.backup.BackupApi.JobStatus;
import net.bombonato.olympus.core.backup.BackupApi.JobType;
import net.bombonato.olympus.core.backup.BackupApi.RestoreSource;
import net.bombonato.olympus.core.backup.PlatformClient.Capability;
import net.bombonato.olympus.core.backup.PlatformClient.RegistryModule;

class BackupServiceTest {

    static final String BACKUP_ID = "olympus-backup-20261121T120000Z-abcdef";
    static final String UPLOAD_ID = "6f1c1d1e-0000-4000-8000-000000000001";
    static final BackupService.Actor ADA = new BackupService.Actor("1", "ada", "acme");

    private final Clock clock = Clock.fixed(Instant.parse("2026-11-21T12:00:00Z"), ZoneOffset.UTC);
    private final BackupJobs jobs = new BackupJobs(clock, 100, new DirectExecutor());
    private final BackupExporter exporter = mock(BackupExporter.class);
    private final BackupRestorer restorer = mock(BackupRestorer.class);
    private final BackupStorage storage = mock(BackupStorage.class);
    private final PlatformClient client = mock(PlatformClient.class);
    private final AuditPublisher audit = mock(AuditPublisher.class);
    private final BackupProperties props = new BackupProperties();
    private final DownloadTickets tickets = new DownloadTickets(clock, Duration.ofMinutes(2));
    private BackupService service;

    /** Runs submitted jobs on the calling thread. */
    static final class DirectExecutor extends AbstractExecutorService {

        private boolean shutdown;

        @Override
        public void execute(Runnable command) {
            command.run();
        }

        @Override
        public void shutdown() {
            shutdown = true;
        }

        @Override
        public List<Runnable> shutdownNow() {
            shutdown = true;
            return List.of();
        }

        @Override
        public boolean isShutdown() {
            return shutdown;
        }

        @Override
        public boolean isTerminated() {
            return shutdown;
        }

        @Override
        public boolean awaitTermination(long timeout, TimeUnit unit) {
            return true;
        }
    }

    @BeforeEach
    void setUp() {
        props.setMaxUploadSize(DataSize.ofBytes(100));
        service = new BackupService(jobs, exporter, restorer, storage, client, tickets, audit, props, clock);
    }

    private static BackupApi.BackupFile meta(String id) {
        return new BackupApi.BackupFile(id, id + ".zip", 10, Instant.EPOCH, "ada", true, "1", 1, true,
                List.of("crm"), List.of(), List.of());
    }

    private static BackupStorage.Stored stored(String id) {
        return new BackupStorage.Stored(meta(id), Path.of("/tmp", id + ".zip"));
    }

    private List<AuditEvent> audited() {
        ArgumentCaptor<AuditEvent> events = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audit, atLeastOnce()).publish(events.capture());
        return events.getAllValues();
    }

    private static HttpStatus statusOf(Runnable action) {
        try {
            action.run();
        } catch (ApiException ex) {
            return ex.status();
        }
        throw new AssertionError("expected an ApiException");
    }

    @Test
    void overviewListsModulesAndSurvivesARegistryOutage() {
        RegistryModule crm = new RegistryModule("crm", "CRM", "1", "http://crm", true, "UP", null,
                new Capability(true, "/internal/e", "/internal/i", null));
        RegistryModule old = new RegistryModule("old", "Old", "1", "http://old", true, "UP", null,
                new Capability(false, null, null, "manifest has no backup capability"));
        RegistryModule bare = new RegistryModule("bare", "Bare", "1", "http://bare", false, "DOWN", null, null);
        when(client.modules()).thenReturn(List.of(crm, old, bare));

        BackupApi.Overview overview = service.overview();

        assertThat(overview.maxUploadBytes()).isEqualTo(100);
        assertThat(overview.busy()).isFalse();
        assertThat(overview.modules()).extracting(BackupApi.ModuleInfo::reason)
                .containsExactly(null, "manifest has no backup capability", null);
        assertThat(overview.modules()).extracting(BackupApi.ModuleInfo::backupSupported)
                .containsExactly(true, false, false);

        when(client.modules()).thenThrow(new BackupException(BackupErrorCode.SERVICE_UNAVAILABLE, "registry down"));
        BackupApi.Overview degraded = service.overview();
        assertThat(degraded.modules()).isEmpty();
        assertThat(degraded.modulesError()).isEqualTo("registry down");
        assertThat(degraded.storageError()).isNull();

        when(storage.problem()).thenReturn(Optional.of("AccessDeniedException: /data/backups/backups"));
        assertThat(service.overview().storageError()).isEqualTo("AccessDeniedException: /data/backups/backups");
    }

    @Test
    void exportRunsTheJobAndAuditsWithoutThePassword() {
        when(exporter.run(any(), any())).thenReturn(stored(BACKUP_ID));
        when(storage.list()).thenReturn(List.of(meta(BACKUP_ID)));

        BackupApi.Job job = service.startExport(new BackupApi.ExportRequest("a very long secret", null, false), ADA);

        assertThat(job.status()).isEqualTo(JobStatus.SUCCEEDED);
        ArgumentCaptor<BackupExporter.Options> options = ArgumentCaptor.forClass(BackupExporter.Options.class);
        verify(exporter).run(any(), options.capture());
        assertThat(options.getValue().includeFiles()).isTrue();
        assertThat(options.getValue().includeModules()).isFalse();
        assertThat(options.getValue().createdBy()).isEqualTo("ada");
        assertThat(options.getValue().password()).containsOnly('\0');
        AuditEvent event = audited().get(0);
        assertThat(event.action()).isEqualTo("EXPORT");
        assertThat(event.service()).isEqualTo("core-service");
        assertThat(event.entity()).isEqualTo("backup");
        assertThat(event.tenantKey()).isEqualTo("acme");
        assertThat(event.details()).contains("encrypted=true").doesNotContain("secret");
        assertThat(service.list()).hasSize(1);
        assertThat(service.jobs()).singleElement().extracting(BackupApi.Job::id).isEqualTo(job.id());
        assertThat(service.job(job.id()).type()).isEqualTo(JobType.EXPORT);
        assertThat(statusOf(() -> service.job("missing"))).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(service.busy()).isFalse();
    }

    @Test
    void shortPasswordsAreRejectedAndEmptyMeansUnencrypted() {
        assertThat(statusOf(() -> service.startExport(new BackupApi.ExportRequest("short", true, true), ADA)))
                .isEqualTo(HttpStatus.BAD_REQUEST);
        when(exporter.run(any(), any())).thenReturn(stored(BACKUP_ID));

        service.startExport(new BackupApi.ExportRequest("", true, true), ADA);

        ArgumentCaptor<BackupExporter.Options> options = ArgumentCaptor.forClass(BackupExporter.Options.class);
        verify(exporter).run(any(), options.capture());
        assertThat(options.getValue().password()).isEmpty();
    }

    @Test
    void automationExportsRunSynchronouslyAsTheAutomationActor() {
        when(exporter.run(any(), any())).thenReturn(stored(BACKUP_ID));

        BackupApi.Job job = service.exportNow(new BackupApi.ExportRequest(null, null, null));

        assertThat(job.status()).isEqualTo(JobStatus.SUCCEEDED);
        assertThat(job.requestedBy()).isEqualTo("system:backup-automation");
        assertThat(audited().get(0).actorUsername()).isEqualTo("system:backup-automation");
        assertThat(audited().get(0).actorId()).isNull();
    }

    @Test
    void submissionFailuresPropagate() {
        BackupJobs busyJobs = mock(BackupJobs.class);
        BackupException busy = new BackupException(BackupErrorCode.BUSY, "busy");
        when(busyJobs.submit(any(), any(), any())).thenThrow(busy);
        when(busyJobs.runNow(any(), any(), any())).thenThrow(busy);
        BackupService busyService = new BackupService(busyJobs, exporter, restorer, storage, client, tickets, audit,
                props, clock);
        when(storage.findUpload(UPLOAD_ID)).thenReturn(Optional.of(new BackupStorage.StoredUpload(
                new BackupApi.Upload(UPLOAD_ID, "b.zip", 1, true, Instant.EPOCH), Path.of("/tmp/u.bin"))));

        BackupApi.ExportRequest request = new BackupApi.ExportRequest("a very long secret", true, true);
        assertThatThrownBy(() -> busyService.startExport(request, ADA)).isSameAs(busy);
        assertThatThrownBy(() -> busyService.exportNow(request)).isSameAs(busy);
        assertThatThrownBy(() -> busyService.startRestore(new BackupApi.RestoreRequest(RestoreSource.UPLOAD,
                UPLOAD_ID, "pw", true, null), ADA)).isSameAs(busy);
    }

    @Test
    void failedExportsAreNotAudited() {
        when(exporter.run(any(), any())).thenThrow(new BackupException(BackupErrorCode.INTERNAL, "disk full"));

        BackupApi.Job job = service.startExport(new BackupApi.ExportRequest(null, null, null), ADA);

        assertThat(job.status()).isEqualTo(JobStatus.FAILED);
        assertThat(job.errorCode()).isEqualTo(BackupErrorCode.INTERNAL);
        verify(audit, never()).publish(any());
    }

    @Test
    void downloadTicketsAreIssuedForExistingBackupsAndConsumedOnce() {
        when(storage.find(BACKUP_ID)).thenReturn(Optional.of(stored(BACKUP_ID)));

        BackupApi.DownloadTicket ticket = service.ticket(BACKUP_ID, ADA);

        assertThat(ticket.url()).startsWith("/api/core/backups/" + BACKUP_ID + "/download?ticket=");
        assertThat(ticket.expiresAt()).isEqualTo(clock.instant().plus(Duration.ofMinutes(2)));
        String token = ticket.url().substring(ticket.url().indexOf("ticket=") + 7);
        assertThat(service.redeem(BACKUP_ID, token).meta().id()).isEqualTo(BACKUP_ID);
        assertThat(audited().get(0).action()).isEqualTo("DOWNLOAD");
        assertThat(audited().get(0).actorUsername()).isEqualTo("ada");
        assertThat(statusOf(() -> service.redeem(BACKUP_ID, token))).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(statusOf(() -> service.ticket("olympus-backup-20200101T000000Z-000000", ADA)))
                .isEqualTo(HttpStatus.NOT_FOUND);

        String orphan = service.ticket(BACKUP_ID, ADA).url().split("ticket=")[1];
        when(storage.find(BACKUP_ID)).thenReturn(Optional.empty());
        assertThat(statusOf(() -> service.redeem(BACKUP_ID, orphan))).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void automationDownloadAndDelete() {
        when(storage.find(BACKUP_ID)).thenReturn(Optional.of(stored(BACKUP_ID)));
        when(storage.delete(BACKUP_ID)).thenReturn(true);

        assertThat(service.automationDownload(BACKUP_ID).meta().id()).isEqualTo(BACKUP_ID);
        service.delete(BACKUP_ID, ADA);

        assertThat(audited()).extracting(AuditEvent::action).containsExactly("DOWNLOAD", "DELETE");
        assertThat(statusOf(() -> service.automationDownload("nope"))).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(statusOf(() -> service.delete("nope", ADA))).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void uploadsAreLimitedAndAudited() throws IOException {
        InputStream body = new ByteArrayInputStream(new byte[] {1});
        when(storage.saveUpload(body, "b.zip", 100)).thenReturn(new BackupStorage.StoredUpload(
                new BackupApi.Upload(UPLOAD_ID, "b.zip", 1, false, Instant.EPOCH), Path.of("/tmp/u.bin")));

        assertThat(service.upload(body, "b.zip", 1, ADA).uploadId()).isEqualTo(UPLOAD_ID);
        assertThat(audited().get(0).action()).isEqualTo("UPLOAD");

        assertThatThrownBy(() -> service.upload(body, "b.zip", 101, ADA)).isInstanceOfSatisfying(BackupException.class,
                ex -> assertThat(ex.code()).isEqualTo(BackupErrorCode.TOO_LARGE));
        when(storage.saveUpload(body, "c.zip", 100)).thenThrow(new IOException("disk"));
        assertThatThrownBy(() -> service.upload(body, "c.zip", -1, ADA)).isInstanceOfSatisfying(BackupException.class,
                ex -> assertThat(ex.code()).isEqualTo(BackupErrorCode.INTERNAL));

        when(storage.deleteUpload(UPLOAD_ID)).thenReturn(true);
        service.deleteUpload(UPLOAD_ID);
        assertThat(statusOf(() -> service.deleteUpload("nope"))).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void restoreRequestsAreValidatedBeforeAnyJobStarts() {
        assertThat(statusOf(() -> service.startRestore(null, ADA))).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(statusOf(() -> service.startRestore(new BackupApi.RestoreRequest(null, "x", null, true, null),
                ADA))).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(statusOf(() -> service.startRestore(new BackupApi.RestoreRequest(RestoreSource.UPLOAD, null, null,
                true, null), ADA))).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(statusOf(() -> service.startRestore(new BackupApi.RestoreRequest(RestoreSource.STORED, BACKUP_ID,
                null, false, "restore"), ADA))).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(statusOf(() -> service.startRestore(new BackupApi.RestoreRequest(RestoreSource.STORED, BACKUP_ID,
                null, null, null), ADA))).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(statusOf(() -> service.startRestore(new BackupApi.RestoreRequest(RestoreSource.UPLOAD, UPLOAD_ID,
                null, true, null), ADA))).isEqualTo(HttpStatus.NOT_FOUND);
        verify(restorer, never()).run(any(), any(), any());
        assertThat(service.jobs()).isEmpty();
    }

    @Test
    void validationAndRestoreAreAudited() {
        Path archive = Path.of("/tmp", BACKUP_ID + ".zip");
        when(storage.find(BACKUP_ID)).thenReturn(Optional.of(stored(BACKUP_ID)));
        BackupApi.Report report = new BackupApi.Report(1, Instant.EPOCH, "1", true, List.of(), List.of("w"), List.of(),
                true);
        when(restorer.run(any(), eq(archive), any())).thenReturn(report);

        BackupApi.Job validation = service.startRestore(new BackupApi.RestoreRequest(RestoreSource.STORED, BACKUP_ID,
                "pw", null, null), ADA);
        BackupApi.Job restore = service.startRestore(new BackupApi.RestoreRequest(RestoreSource.STORED, BACKUP_ID,
                "pw", false, BackupApi.RESTORE_CONFIRMATION), ADA);

        assertThat(validation.type()).isEqualTo(JobType.VALIDATE);
        assertThat(restore.type()).isEqualTo(JobType.RESTORE);
        assertThat(restore.report()).isEqualTo(report);
        ArgumentCaptor<BackupRestorer.Options> options = ArgumentCaptor.forClass(BackupRestorer.Options.class);
        verify(restorer, times(2)).run(any(), eq(archive), options.capture());
        assertThat(options.getAllValues()).extracting(BackupRestorer.Options::dryRun).containsExactly(true, false);
        assertThat(options.getAllValues().get(1).password()).containsOnly('\0');
        assertThat(audited()).extracting(AuditEvent::action).containsExactly("VALIDATE", "RESTORE");
        assertThat(audited().get(1).details()).isEqualTo("source=STORED, warnings=1");
    }

    @Test
    void failedRestoresAreAuditedWithTheirCode() {
        when(storage.findUpload(UPLOAD_ID)).thenReturn(Optional.of(new BackupStorage.StoredUpload(
                new BackupApi.Upload(UPLOAD_ID, "b.zip", 1, true, Instant.EPOCH), Path.of("/tmp/u.bin"))));
        when(restorer.run(any(), any(), any())).thenThrow(new BackupException(BackupErrorCode.WRONG_PASSWORD, "Wrong"));

        BackupApi.Job job = service.startRestore(new BackupApi.RestoreRequest(RestoreSource.UPLOAD, UPLOAD_ID, null,
                true, null), ADA);

        assertThat(job.status()).isEqualTo(JobStatus.FAILED);
        assertThat(job.errorCode()).isEqualTo(BackupErrorCode.WRONG_PASSWORD);
        assertThat(audited().get(0).action()).isEqualTo("VALIDATE_FAILED");
        assertThat(audited().get(0).details()).isEqualTo("source=UPLOAD, code=WRONG_PASSWORD");
    }

    @Test
    void auditOutagesDoNotBreakOperations() {
        when(storage.delete(BACKUP_ID)).thenReturn(true);
        doThrow(new IllegalStateException("core down")).when(audit).publish(any());

        service.delete(BACKUP_ID, ADA);

        verify(storage).delete(BACKUP_ID);
    }

    @Test
    void housekeepingAppliesRetentionAndPurgesUploads() {
        props.setRetentionCount(3);
        props.setRetentionDays(7);
        when(storage.available()).thenReturn(true);
        when(storage.applyRetention(3, 7)).thenReturn(List.of("a"));
        when(storage.purgeUploads(any())).thenReturn(2);

        service.housekeeping();

        verify(storage).purgeUploads(props.getUploadTtl());
        when(storage.applyRetention(anyInt(), anyInt())).thenReturn(List.of());
        when(storage.purgeUploads(any())).thenReturn(0);
        service.housekeeping();

        when(storage.applyRetention(anyInt(), anyInt())).thenThrow(new UncheckedIOException(new IOException("x")));
        service.housekeeping();
    }

    @Test
    void housekeepingWaitsForRunningJobs() {
        BackupJobs busyJobs = mock(BackupJobs.class);
        when(busyJobs.busy()).thenReturn(true);
        new BackupService(busyJobs, exporter, restorer, storage, client, tickets, audit, props, clock).housekeeping();
        verify(storage, never()).applyRetention(anyInt(), anyInt());
    }

    @Test
    void housekeepingSkipsAnUnavailableDirectory() {
        when(storage.available()).thenReturn(false);
        service.housekeeping();
        verify(storage, never()).applyRetention(anyInt(), anyInt());
        verify(storage, never()).purgeUploads(any());
    }

    @Test
    void actorsComeFromThePrincipal() {
        UUID id = UUID.randomUUID();
        OlympusPrincipal principal = TestPrincipals.of(id, "acme", true);
        assertThat(BackupService.Actor.of(principal)).isEqualTo(new BackupService.Actor(id.toString(), "ada", "acme"));
        assertThat(BackupService.Actor.of(TestPrincipals.of(null, "acme", false)).userId()).isNull();
    }

    @Test
    void submittedWorkIsHandedTheJob() {
        BackupJobs captured = mock(BackupJobs.class);
        BackupJob job = new BackupJob("j", JobType.EXPORT, "ada", clock);
        when(captured.submit(any(), any(), any())).thenAnswer(inv -> {
            Consumer<BackupJob> work = inv.getArgument(2);
            work.accept(job);
            return job;
        });
        when(exporter.run(any(), any())).thenReturn(stored(BACKUP_ID));
        new BackupService(captured, exporter, restorer, storage, client, tickets, audit, props, clock)
                .startExport(new BackupApi.ExportRequest(null, null, null), ADA);
        verify(exporter).run(eq(job), any());
    }
}
