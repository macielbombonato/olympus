package net.bombonato.olympus.example.backup;

import java.io.IOException;
import java.io.InputStream;

import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import net.bombonato.olympus.example.backup.TaskBackup.ImportReport;
import net.bombonato.olympus.sdk.backup.BackupServiceToken;
import net.bombonato.olympus.sdk.manifest.ModuleManifest;

/**
 * Backup contract declared in the manifest with {@code .backup()}: core-service calls these paths (never the browser;
 * the gateway blocks {@code /internal/**}) with a short-lived service token. User tokens get 403, even root.
 */
@RestController
@RequestMapping("/internal/olympus/backup")
// The service token has no permission: authentication here, the backup claims checked by BackupServiceToken.
@PreAuthorize("isAuthenticated()")
public class TaskBackupController {

    private final TaskBackup backup;
    private final ModuleManifest manifest;

    public TaskBackupController(TaskBackup backup, ModuleManifest manifest) {
        this.backup = backup;
        this.manifest = manifest;
    }

    @GetMapping("/export")
    public void export(@AuthenticationPrincipal Jwt token, HttpServletResponse response) throws IOException {
        BackupServiceToken.require(token, manifest, BackupServiceToken.SCOPE_EXPORT);
        response.setContentType(MediaType.APPLICATION_OCTET_STREAM_VALUE);
        backup.export(response.getOutputStream());
    }

    @PostMapping(path = "/import", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    public ImportReport importDump(@AuthenticationPrincipal Jwt token,
            @RequestParam(defaultValue = "true") boolean dryRun, InputStream body) throws IOException {
        BackupServiceToken.require(token, manifest, BackupServiceToken.SCOPE_IMPORT);
        return backup.importDump(body, dryRun);
    }
}
