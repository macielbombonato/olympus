package net.bombonato.olympus.core.backup;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;

import jakarta.servlet.http.HttpServletRequest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import net.bombonato.olympus.common.backup.BackupErrorCode;
import net.bombonato.olympus.common.backup.BackupException;
import net.bombonato.olympus.common.security.CurrentUser;

/**
 * Platform backup and restore (platform-level: every tenant is included). Exporting, listing, downloading and
 * deleting need {@code BACKUP_EXPORT}; uploading, validating and restoring need {@code BACKUP_IMPORT}.
 */
@RestController
@RequestMapping("/backups")
public class BackupController {

    static final String EITHER = "@perm.has('BACKUP_EXPORT') or @perm.has('BACKUP_IMPORT')";
    static final String EXPORT = "@perm.has('BACKUP_EXPORT')";
    static final String IMPORT = "@perm.has('BACKUP_IMPORT')";
    static final String FILE_NAME_HEADER = "X-Backup-File-Name";
    private static final Logger log = LoggerFactory.getLogger(BackupController.class);

    private final BackupService backups;

    public BackupController(BackupService backups) {
        this.backups = backups;
    }

    @GetMapping("/overview")
    @PreAuthorize(EITHER)
    public BackupApi.Overview overview() {
        return backups.overview();
    }

    @GetMapping
    @PreAuthorize(EITHER)
    public List<BackupApi.BackupFile> list() {
        return backups.list();
    }

    @PostMapping
    @PreAuthorize(EXPORT)
    public ResponseEntity<BackupApi.Job> export(@RequestBody(required = false) BackupApi.ExportRequest request) {
        BackupApi.ExportRequest body = request == null ? new BackupApi.ExportRequest(null, null, null) : request;
        return ResponseEntity.accepted().body(backups.startExport(body, actor()));
    }

    @PostMapping("/{id}/download-ticket")
    @PreAuthorize(EXPORT)
    public BackupApi.DownloadTicket ticket(@PathVariable String id) {
        return backups.ticket(id, actor());
    }

    /** Public at the filter ({@code olympus.public-paths}): authorized by the single-use ticket. */
    @GetMapping("/{id}/download")
    public ResponseEntity<FileSystemResource> download(@PathVariable String id, @RequestParam String ticket)
            throws IOException {
        return file(backups.redeem(id, ticket));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize(EXPORT)
    public ResponseEntity<Void> delete(@PathVariable String id) {
        backups.delete(id, actor());
        return ResponseEntity.noContent().build();
    }

    /** Raw body (not multipart), streamed to disk: the multipart size limit does not apply here. */
    @PostMapping("/uploads")
    @PreAuthorize(IMPORT)
    public ResponseEntity<BackupApi.Upload> upload(HttpServletRequest request,
            @RequestHeader(name = FILE_NAME_HEADER, required = false) String fileName) throws IOException {
        BackupApi.Upload upload = backups.upload(request.getInputStream(), decode(fileName),
                request.getContentLengthLong(), actor());
        return ResponseEntity.status(HttpStatus.CREATED).body(upload);
    }

    @DeleteMapping("/uploads/{uploadId}")
    @PreAuthorize(IMPORT)
    public ResponseEntity<Void> deleteUpload(@PathVariable String uploadId) {
        backups.deleteUpload(uploadId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/restore")
    @PreAuthorize(IMPORT)
    public ResponseEntity<BackupApi.Job> restore(@RequestBody BackupApi.RestoreRequest request) {
        return ResponseEntity.accepted().body(backups.startRestore(request, actor()));
    }

    @GetMapping("/jobs")
    @PreAuthorize(EITHER)
    public List<BackupApi.Job> jobs() {
        return backups.jobs();
    }

    @GetMapping("/jobs/{id}")
    @PreAuthorize(EITHER)
    public BackupApi.Job job(@PathVariable String id) {
        return backups.job(id);
    }

    @ExceptionHandler(BackupException.class)
    public ProblemDetail backupFailed(BackupException ex) {
        return problem(ex);
    }

    @ExceptionHandler(BackupJobs.RateLimitedException.class)
    public ProblemDetail rateLimited(BackupJobs.RateLimitedException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, ex.getMessage());
    }

    static ProblemDetail problem(BackupException ex) {
        HttpStatus status = status(ex.code());
        if (status.is5xxServerError()) {
            log.warn("Backup request failed: {} {}", ex.code(), ex.getMessage());
        }
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, ex.getMessage());
        problem.setProperty("code", ex.code().name());
        return problem;
    }

    static HttpStatus status(BackupErrorCode code) {
        return switch (code) {
            case BUSY -> HttpStatus.CONFLICT;
            case TOO_LARGE -> HttpStatus.PAYLOAD_TOO_LARGE;
            case INTERNAL -> HttpStatus.INTERNAL_SERVER_ERROR;
            case SERVICE_UNAVAILABLE -> HttpStatus.BAD_GATEWAY;
            case STORAGE_UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
            case WRONG_PASSWORD, PASSWORD_REQUIRED, CORRUPTED, CHECKSUM_MISMATCH, UNSUPPORTED_FORMAT, SCHEMA_TOO_NEW,
                    UNSAFE_ENTRY, INVALID_DUMP -> HttpStatus.UNPROCESSABLE_ENTITY;
        };
    }

    static ResponseEntity<FileSystemResource> file(BackupStorage.Stored stored) throws IOException {
        FileSystemResource resource = new FileSystemResource(stored.path());
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .contentLength(resource.contentLength())
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(stored.meta().fileName()).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .cacheControl(CacheControl.noStore())
                .body(resource);
    }

    static String decode(String header) {
        if (header == null) {
            return null;
        }
        try {
            return URLDecoder.decode(header, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static BackupService.Actor actor() {
        return BackupService.Actor.of(CurrentUser.get());
    }
}
