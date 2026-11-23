package net.bombonato.olympus.core.backup;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Arrays;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

import net.bombonato.olympus.common.audit.AuditEvent;
import net.bombonato.olympus.common.audit.AuditPublisher;
import net.bombonato.olympus.common.backup.BackupErrorCode;
import net.bombonato.olympus.common.backup.BackupException;
import net.bombonato.olympus.common.security.OlympusPrincipal;
import net.bombonato.olympus.common.web.ApiException;
import net.bombonato.olympus.core.backup.BackupApi.JobType;
import net.bombonato.olympus.core.backup.BackupApi.RestoreSource;
import net.bombonato.olympus.core.backup.PlatformClient.RegistryModule;

/** Entry point of the backup feature: validates requests, starts jobs, serves files and writes the audit trail. */
public class BackupService {

    private static final Logger log = LoggerFactory.getLogger(BackupService.class);
    static final String SERVICE = "core-service";
    static final String ENTITY = "backup";
    static final String DOWNLOAD_PATH = "/api/core/backups/%s/download?ticket=%s";

    /** Who triggered an operation (never carries credentials). */
    public record Actor(String userId, String username, String tenantKey) {

        public static final Actor AUTOMATION = new Actor(null, "system:backup-automation", null);

        public static Actor of(OlympusPrincipal principal) {
            return new Actor(principal.userId() == null ? null : principal.userId().toString(), principal.username(),
                    principal.tenantKey());
        }
    }

    private final BackupJobs jobs;
    private final BackupExporter exporter;
    private final BackupRestorer restorer;
    private final BackupStorage storage;
    private final PlatformClient client;
    private final DownloadTickets tickets;
    private final AuditPublisher audit;
    private final BackupProperties props;
    private final Clock clock;

    public BackupService(BackupJobs jobs, BackupExporter exporter, BackupRestorer restorer, BackupStorage storage,
            PlatformClient client, DownloadTickets tickets, AuditPublisher audit, BackupProperties props,
            Clock clock) {
        this.jobs = jobs;
        this.exporter = exporter;
        this.restorer = restorer;
        this.storage = storage;
        this.client = client;
        this.tickets = tickets;
        this.audit = audit;
        this.props = props;
        this.clock = clock;
    }

    public BackupApi.Overview overview() {
        List<BackupApi.ModuleInfo> modules = List.of();
        String modulesError = null;
        try {
            modules = client.modules().stream().map(BackupService::moduleInfo).toList();
        } catch (BackupException ex) {
            modulesError = ex.getMessage();
        }
        return new BackupApi.Overview(props.getMaxUploadSize().toBytes(), props.getRetentionCount(),
                props.getRetentionDays(), props.getMinPasswordLength(), jobs.busy(), modules, modulesError,
                storage.problem().orElse(null));
    }

    static BackupApi.ModuleInfo moduleInfo(RegistryModule module) {
        String reason = module.backupSupported() || module.backup() == null ? null : module.backup().reason();
        return new BackupApi.ModuleInfo(module.key(), module.name(), module.enabled(), module.healthStatus(),
                module.backupSupported(), reason);
    }

    public List<BackupApi.BackupFile> list() {
        return storage.list();
    }

    public BackupApi.Job startExport(BackupApi.ExportRequest request, Actor actor) {
        char[] password = checkPassword(request);
        try {
            return jobs.submit(JobType.EXPORT, actor.username(), job -> export(job, request, password, actor)).view();
        } catch (RuntimeException ex) {
            Arrays.fill(password, '\0');
            throw ex;
        }
    }

    /** Synchronous export for automation (CronJob through the internal endpoint). */
    public BackupApi.Job exportNow(BackupApi.ExportRequest request) {
        char[] password = checkPassword(request);
        try {
            return jobs.runNow(JobType.EXPORT, Actor.AUTOMATION.username(),
                    job -> export(job, request, password, Actor.AUTOMATION)).view();
        } catch (RuntimeException ex) {
            Arrays.fill(password, '\0');
            throw ex;
        }
    }

    private char[] checkPassword(BackupApi.ExportRequest request) {
        String password = request == null ? null : request.password();
        if (password == null || password.isEmpty()) {
            return new char[0];
        }
        if (password.length() < props.getMinPasswordLength()) {
            throw ApiException.badRequest("The backup password must have at least " + props.getMinPasswordLength()
                    + " characters");
        }
        return password.toCharArray();
    }

    private void export(BackupJob job, BackupApi.ExportRequest request, char[] password, Actor actor) {
        try {
            BackupStorage.Stored stored = exporter.run(job, new BackupExporter.Options(password, request.files(),
                    request.modules(), actor.username()));
            BackupApi.BackupFile meta = stored.meta();
            record(actor, meta.id(), "EXPORT", "encrypted=" + meta.encrypted() + ", files=" + meta.includesFiles()
                    + ", modules=" + meta.modulesIncluded().size() + ", skippedModules="
                    + meta.modulesSkipped().size() + ", bytes=" + meta.sizeBytes());
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    public BackupApi.DownloadTicket ticket(String id, Actor actor) {
        storage.find(id).orElseThrow(() -> ApiException.notFound("Backup"));
        DownloadTickets.Issued issued = tickets.issue(id, actor);
        return new BackupApi.DownloadTicket(DOWNLOAD_PATH.formatted(id, issued.token()), issued.expiresAt());
    }

    /** Resolves a download for the browser; the ticket is consumed even when the file is gone. */
    public BackupStorage.Stored redeem(String id, String ticket) {
        DownloadTickets.Ticket redeemed = tickets.consume(ticket, id)
                .orElseThrow(() -> ApiException.forbidden("The download link is invalid or expired"));
        BackupStorage.Stored stored = storage.find(id).orElseThrow(() -> ApiException.notFound("Backup"));
        record(redeemed.actor(), id, "DOWNLOAD", stored.meta().fileName());
        return stored;
    }

    public BackupStorage.Stored automationDownload(String id) {
        BackupStorage.Stored stored = storage.find(id).orElseThrow(() -> ApiException.notFound("Backup"));
        record(Actor.AUTOMATION, id, "DOWNLOAD", stored.meta().fileName());
        return stored;
    }

    public void delete(String id, Actor actor) {
        if (!storage.delete(id)) {
            throw ApiException.notFound("Backup");
        }
        record(actor, id, "DELETE", null);
    }

    public BackupApi.Upload upload(InputStream body, String fileName, long contentLength, Actor actor) {
        long max = props.getMaxUploadSize().toBytes();
        if (contentLength > max) {
            throw new BackupException(BackupErrorCode.TOO_LARGE, "Backup file exceeds the upload limit");
        }
        try {
            BackupApi.Upload upload = storage.saveUpload(body, fileName, max).meta();
            record(actor, upload.uploadId(), "UPLOAD", upload.fileName() + ", bytes=" + upload.sizeBytes()
                    + ", encrypted=" + upload.encrypted());
            return upload;
        } catch (IOException ex) {
            throw new BackupException(BackupErrorCode.INTERNAL, "The upload could not be stored");
        }
    }

    public void deleteUpload(String id) {
        if (!storage.deleteUpload(id)) {
            throw ApiException.notFound("Upload");
        }
    }

    public BackupApi.Job startRestore(BackupApi.RestoreRequest request, Actor actor) {
        if (request == null || request.source() == null || request.id() == null) {
            throw ApiException.badRequest("source and id are required");
        }
        boolean dryRun = request.simulate();
        if (!dryRun && !BackupApi.RESTORE_CONFIRMATION.equals(request.confirmation())) {
            throw ApiException.badRequest("Type " + BackupApi.RESTORE_CONFIRMATION + " to confirm the restore");
        }
        Path archive = resolve(request.source(), request.id());
        char[] password = request.password() == null ? new char[0] : request.password().toCharArray();
        JobType type = dryRun ? JobType.VALIDATE : JobType.RESTORE;
        try {
            return jobs.submit(type, actor.username(), job -> restore(job, archive, password, dryRun, request, actor))
                    .view();
        } catch (RuntimeException ex) {
            Arrays.fill(password, '\0');
            throw ex;
        }
    }

    private Path resolve(RestoreSource source, String id) {
        return switch (source) {
            case UPLOAD -> storage.findUpload(id).map(BackupStorage.StoredUpload::path)
                    .orElseThrow(() -> ApiException.notFound("Upload"));
            case STORED -> storage.find(id).map(BackupStorage.Stored::path)
                    .orElseThrow(() -> ApiException.notFound("Backup"));
        };
    }

    private void restore(BackupJob job, Path archive, char[] password, boolean dryRun,
            BackupApi.RestoreRequest request, Actor actor) {
        String action = dryRun ? "VALIDATE" : "RESTORE";
        try {
            BackupApi.Report report = restorer.run(job, archive, new BackupRestorer.Options(password, dryRun));
            job.report(report);
            record(actor, request.id(), action, "source=" + request.source() + ", warnings="
                    + report.warnings().size());
        } catch (BackupException ex) {
            record(actor, request.id(), action + "_FAILED", "source=" + request.source() + ", code=" + ex.code());
            throw ex;
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    public List<BackupApi.Job> jobs() {
        return jobs.recent().stream().map(BackupJob::view).toList();
    }

    public BackupApi.Job job(String id) {
        return jobs.find(id).map(BackupJob::view).orElseThrow(() -> ApiException.notFound("Job"));
    }

    public boolean busy() {
        return jobs.busy();
    }

    /** Hourly: applies the retention policy and drops stale uploads. */
    @Scheduled(fixedDelayString = "${olympus.backup.housekeeping-interval:PT1H}", initialDelayString = "PT5M")
    public void housekeeping() {
        if (jobs.busy() || !storage.available()) {
            return;
        }
        try {
            int pruned = storage.applyRetention(props.getRetentionCount(), props.getRetentionDays()).size();
            int purged = storage.purgeUploads(props.getUploadTtl());
            if (pruned + purged > 0) {
                log.info("Backup housekeeping removed {} backup(s) and {} stale upload(s)", pruned, purged);
            }
        } catch (UncheckedIOException ex) {
            log.warn("Backup housekeeping failed: {}", ex.getMessage());
        }
    }

    private void record(Actor actor, String entityId, String action, String details) {
        try {
            audit.publish(new AuditEvent(SERVICE, ENTITY, entityId, action, actor.tenantKey(), actor.userId(),
                    actor.username(), details, clock.instant()));
        } catch (RuntimeException ex) {
            log.warn("Could not record the backup audit event {} {}", action, entityId);
        }
    }
}
