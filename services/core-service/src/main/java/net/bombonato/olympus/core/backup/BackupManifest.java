package net.bombonato.olympus.core.backup;

import java.time.Instant;
import java.util.List;

/**
 * {@code manifest.json}, the last entry of every backup archive: what is inside, which schema version each
 * service had, and the size + SHA-256 of every other entry (verified before anything is restored).
 */
public record BackupManifest(
        String format,
        int formatVersion,
        Instant createdAt,
        String createdBy,
        String platformVersion,
        boolean includesFiles,
        boolean includesModules,
        List<ServiceEntry> services,
        List<ModuleEntry> modules,
        List<ModuleSkip> modulesSkipped,
        FilesSummary files,
        List<Entry> entries,
        List<String> warnings) {

    public static final String FORMAT = "olympus-backup";
    public static final int FORMAT_VERSION = 1;
    public static final String ENTRY_NAME = "manifest.json";

    /** A platform service dump ({@code services/<name>.ndjson}) with its Flyway schema version. */
    public record ServiceEntry(String name, String schemaVersion, long tables, long rows, String entry) {
    }

    /** An opaque module export ({@code modules/<key>.bin}). */
    public record ModuleEntry(String key, String name, String version, String entry) {
    }

    /** A registered module that is not in the backup, and why. */
    public record ModuleSkip(String key, String name, String reason) {
    }

    public record FilesSummary(long count, long bytes) {
    }

    public record Entry(String name, long size, String sha256) {
    }
}
