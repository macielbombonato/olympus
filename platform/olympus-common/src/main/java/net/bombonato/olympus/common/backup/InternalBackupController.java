package net.bombonato.olympus.common.backup;

import java.io.IOException;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Service side of the platform backup, called only by core-service over the internal network. The path is under
 * {@code /internal/} so the shared {@code X-Internal-Key} filter guards it and the gateway never exposes it.
 */
@RestController
@RequestMapping("/internal/backup")
public class InternalBackupController {

    public static final String NDJSON = "application/x-ndjson";
    private static final Logger log = LoggerFactory.getLogger(InternalBackupController.class);

    private final ServiceBackupEngine engine;

    public InternalBackupController(ServiceBackupEngine engine) {
        this.engine = engine;
    }

    @GetMapping("/info")
    public ServiceBackupInfo info() {
        return engine.info();
    }

    @GetMapping("/export")
    public void export(HttpServletResponse response) throws IOException {
        response.setContentType(NDJSON);
        response.setCharacterEncoding("UTF-8");
        ServiceBackupInfo info = engine.export(response.getOutputStream());
        log.info("Backup export of {} (schema {}) streamed", info.service(), info.schemaVersion());
    }

    @PostMapping("/import")
    public ServiceImportReport importDump(@RequestParam(defaultValue = "true") boolean dryRun,
            HttpServletRequest request) throws IOException {
        ServiceImportReport report = engine.importDump(request.getInputStream(), dryRun);
        log.info("Backup {} of {}: {} rows in {} tables, {} warnings", dryRun ? "validation" : "restore",
                report.service(), report.rows(), report.tables().size(), report.warnings().size());
        return report;
    }

    @ExceptionHandler(BackupException.class)
    public ProblemDetail backupFailed(BackupException ex) {
        HttpStatus status = ex.code() == BackupErrorCode.INTERNAL ? HttpStatus.INTERNAL_SERVER_ERROR
                : HttpStatus.UNPROCESSABLE_ENTITY;
        log.warn("Backup operation of {} failed: {} {}", engine.service(), ex.code(), ex.getMessage());
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, ex.getMessage());
        problem.setProperty("code", ex.code().name());
        return problem;
    }
}
