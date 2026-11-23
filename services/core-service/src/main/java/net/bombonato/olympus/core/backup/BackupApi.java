package net.bombonato.olympus.core.backup;

import java.time.Instant;
import java.util.List;

import net.bombonato.olympus.common.backup.BackupErrorCode;

/** JSON contract of the backup endpoints (mirrored by {@code frontend/src/api/backup.ts}). */
public final class BackupApi {

    public static final String RESTORE_CONFIRMATION = "RESTORE";

    private BackupApi() {
    }

    public enum JobType { EXPORT, VALIDATE, RESTORE }

    public enum JobStatus { QUEUED, RUNNING, SUCCEEDED, FAILED }

    public enum StepKey {
        PREPARE, AUTH, REGISTRY, CORE, FILES, MODULES, FINALIZE,
        EXTRACT, VERIFY, VALIDATE, RESTORE_AUTH, RESTORE_REGISTRY, RESTORE_CORE, RESTORE_FILES, RESTORE_MODULES,
        REFRESH, HEALTH
    }

    public enum StepStatus { PENDING, RUNNING, DONE, WARNING, FAILED, SKIPPED }

    public enum ComponentKind { SERVICE, FILES, MODULE }

    public enum ComponentStatus { INCLUDED, VALID, RESTORED, SKIPPED, FAILED }

    public enum RestoreSource { UPLOAD, STORED }

    public record Step(StepKey key, StepStatus status, String detail) {
    }

    public record TableReport(String name, long rows, List<String> skippedColumns) {
    }

    public record Component(String name, ComponentKind kind, ComponentStatus status, String schemaVersion,
            String targetSchemaVersion, List<TableReport> tables, Long rows, Long files, Long bytes, String detail) {
    }

    public record ModuleSkip(String key, String name, String reason) {
    }

    public record Report(int formatVersion, Instant backupCreatedAt, String platformVersion, boolean encrypted,
            List<Component> components, List<String> warnings, List<ModuleSkip> modulesWithoutBackup,
            boolean sessionInvalidated) {
    }

    public record Job(String id, JobType type, JobStatus status, Instant createdAt, Instant startedAt,
            Instant finishedAt, String requestedBy, int progress, StepKey currentStep, List<Step> steps, String error,
            BackupErrorCode errorCode, String backupId, Report report) {
    }

    public record BackupFile(String id, String fileName, long sizeBytes, Instant createdAt, String createdBy,
            boolean encrypted, String platformVersion, int formatVersion, boolean includesFiles,
            List<String> modulesIncluded, List<ModuleSkip> modulesSkipped, List<String> warnings) {
    }

    public record ModuleInfo(String key, String name, boolean enabled, String healthStatus, boolean backupSupported,
            String reason) {
    }

    public record Overview(long maxUploadBytes, int retentionCount, int retentionDays, int minPasswordLength,
            boolean busy, List<ModuleInfo> modules, String modulesError, String storageError) {
    }

    public record Upload(String uploadId, String fileName, long sizeBytes, boolean encrypted, Instant uploadedAt) {
    }

    public record DownloadTicket(String url, Instant expiresAt) {
    }

    public record ExportRequest(String password, Boolean includeFiles, Boolean includeModules) {

        public boolean files() {
            return includeFiles == null || includeFiles;
        }

        public boolean modules() {
            return includeModules == null || includeModules;
        }

        @Override
        public String toString() {
            return "ExportRequest[encrypted=" + (password != null && !password.isEmpty()) + ", includeFiles="
                    + files() + ", includeModules=" + modules() + "]";
        }
    }

    public record RestoreRequest(RestoreSource source, String id, String password, Boolean dryRun,
            String confirmation) {

        public boolean simulate() {
            return dryRun == null || dryRun;
        }

        @Override
        public String toString() {
            return "RestoreRequest[source=" + source + ", id=" + id + ", dryRun=" + simulate() + "]";
        }
    }
}
