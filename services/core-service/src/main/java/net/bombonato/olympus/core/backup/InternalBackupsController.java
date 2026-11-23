package net.bombonato.olympus.core.backup;

import java.io.IOException;

import org.springframework.core.io.FileSystemResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import net.bombonato.olympus.common.backup.BackupException;
import net.bombonato.olympus.core.backup.BackupApi.JobStatus;

/**
 * Automation entry point (e.g. the optional Kubernetes CronJob), guarded by {@code X-Internal-Key} and never routed
 * by the gateway. The export runs synchronously so a simple script can wait for it and then download the file.
 */
@RestController
@RequestMapping("/internal/backups")
public class InternalBackupsController {

    private final BackupService backups;

    public InternalBackupsController(BackupService backups) {
        this.backups = backups;
    }

    @PostMapping
    public ResponseEntity<BackupApi.Job> export(@RequestBody(required = false) BackupApi.ExportRequest request) {
        BackupApi.ExportRequest body = request == null ? new BackupApi.ExportRequest(null, null, null) : request;
        BackupApi.Job job = backups.exportNow(body);
        HttpStatus status = job.status() == JobStatus.SUCCEEDED ? HttpStatus.OK : HttpStatus.INTERNAL_SERVER_ERROR;
        return ResponseEntity.status(status).body(job);
    }

    @GetMapping("/{id}/download")
    public ResponseEntity<FileSystemResource> download(@PathVariable String id) throws IOException {
        return BackupController.file(backups.automationDownload(id));
    }

    @ExceptionHandler(BackupException.class)
    public ProblemDetail backupFailed(BackupException ex) {
        return BackupController.problem(ex);
    }

    @ExceptionHandler(BackupJobs.RateLimitedException.class)
    public ProblemDetail rateLimited(BackupJobs.RateLimitedException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, ex.getMessage());
    }
}
