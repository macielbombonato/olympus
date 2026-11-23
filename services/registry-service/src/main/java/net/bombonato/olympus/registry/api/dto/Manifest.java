package net.bombonato.olympus.registry.api.dto;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import net.bombonato.olympus.registry.domain.MenuItem;

/**
 * Module manifest served at {@code GET {baseUrl}/.well-known/module-manifest}. {@code capabilities} and
 * {@code backup} are optional (older modules omit them); unknown capabilities are ignored.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record Manifest(
        String key,
        String name,
        String version,
        String description,
        String routePrefix,
        String healthPath,
        Ui ui,
        List<MenuItem> menu,
        List<PermissionDto> permissions,
        List<String> publicPaths,
        Map<String, Object> i18n,
        List<String> capabilities,
        Backup backup) {

    public static final String CAPABILITY_BACKUP = "backup";
    public static final String DEFAULT_BACKUP_EXPORT_PATH = "/internal/olympus/backup/export";
    public static final String DEFAULT_BACKUP_IMPORT_PATH = "/internal/olympus/backup/import";
    /** Backup endpoints must live under {@code /internal/} (blocked by the gateway, never exposed to browsers). */
    public static final Pattern SAFE_BACKUP_PATH = Pattern.compile("^/internal/[A-Za-z0-9/_.-]{1,200}$");

    public Manifest {
        capabilities = capabilities == null ? List.of() : capabilities.stream().filter(c -> c != null).toList();
    }

    /** Manifest without capabilities (pre-backup modules). */
    public Manifest(String key, String name, String version, String description, String routePrefix,
            String healthPath, Ui ui, List<MenuItem> menu, List<PermissionDto> permissions, List<String> publicPaths,
            Map<String, Object> i18n) {
        this(key, name, version, description, routePrefix, healthPath, ui, menu, permissions, publicPaths, i18n,
                List.of(), null);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Ui(String url, String icon) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Backup(String exportPath, String importPath) {
    }

    public String uiUrl() {
        return ui == null ? null : ui.url();
    }

    public String uiIcon() {
        return ui == null ? null : ui.icon();
    }

    /** {@code capabilities: ["backup"]} and/or a {@code backup} object. */
    @JsonIgnore
    public boolean declaresBackup() {
        return capabilities.contains(CAPABILITY_BACKUP) || backup != null;
    }

    @JsonIgnore
    public String backupExportPath() {
        return backup == null || backup.exportPath() == null ? DEFAULT_BACKUP_EXPORT_PATH : backup.exportPath();
    }

    @JsonIgnore
    public String backupImportPath() {
        return backup == null || backup.importPath() == null ? DEFAULT_BACKUP_IMPORT_PATH : backup.importPath();
    }

    /** {@code null} when backup is not declared or its paths are safe; otherwise why the declaration is refused. */
    @JsonIgnore
    public String backupPathError() {
        if (!declaresBackup()) {
            return null;
        }
        return isSafeBackupPath(backupExportPath()) && isSafeBackupPath(backupImportPath())
                ? null : "Backup paths must be under /internal/";
    }

    public static boolean isSafeBackupPath(String path) {
        return path != null && SAFE_BACKUP_PATH.matcher(path).matches() && !path.contains("..");
    }
}
