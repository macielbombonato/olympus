package net.bombonato.olympus.core.backup;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.bombonato.olympus.common.backup.BackupErrorCode;
import net.bombonato.olympus.core.backup.BackupApi.JobStatus;
import net.bombonato.olympus.core.backup.BackupApi.JobType;
import net.bombonato.olympus.core.backup.BackupApi.Report;
import net.bombonato.olympus.core.backup.BackupApi.Step;
import net.bombonato.olympus.core.backup.BackupApi.StepKey;
import net.bombonato.olympus.core.backup.BackupApi.StepStatus;

/** Mutable, thread-safe state of one asynchronous backup / validation / restore job. */
public final class BackupJob {

    static final List<StepKey> EXPORT_STEPS = List.of(StepKey.PREPARE, StepKey.AUTH, StepKey.REGISTRY, StepKey.CORE,
            StepKey.FILES, StepKey.MODULES, StepKey.FINALIZE);
    static final List<StepKey> VALIDATE_STEPS = List.of(StepKey.EXTRACT, StepKey.VERIFY, StepKey.VALIDATE);
    static final List<StepKey> RESTORE_STEPS = List.of(StepKey.EXTRACT, StepKey.VERIFY, StepKey.VALIDATE,
            StepKey.RESTORE_AUTH, StepKey.RESTORE_REGISTRY, StepKey.RESTORE_CORE, StepKey.RESTORE_FILES,
            StepKey.RESTORE_MODULES, StepKey.REFRESH, StepKey.HEALTH);

    private final String id;
    private final JobType type;
    private final String requestedBy;
    private final Instant createdAt;
    private final Clock clock;
    private final Map<StepKey, Step> steps = new LinkedHashMap<>();
    private JobStatus status = JobStatus.QUEUED;
    private Instant startedAt;
    private Instant finishedAt;
    private StepKey currentStep;
    private String error;
    private BackupErrorCode errorCode;
    private String backupId;
    private Report report;

    public BackupJob(String id, JobType type, String requestedBy, Clock clock) {
        this.id = id;
        this.type = type;
        this.requestedBy = requestedBy;
        this.clock = clock;
        this.createdAt = clock.instant();
        for (StepKey key : stepsFor(type)) {
            steps.put(key, new Step(key, StepStatus.PENDING, null));
        }
    }

    static List<StepKey> stepsFor(JobType type) {
        return switch (type) {
            case EXPORT -> EXPORT_STEPS;
            case VALIDATE -> VALIDATE_STEPS;
            case RESTORE -> RESTORE_STEPS;
        };
    }

    public String id() {
        return id;
    }

    public JobType type() {
        return type;
    }

    public String requestedBy() {
        return requestedBy;
    }

    public synchronized JobStatus status() {
        return status;
    }

    public synchronized void start() {
        status = JobStatus.RUNNING;
        startedAt = clock.instant();
    }

    public synchronized void begin(StepKey key) {
        currentStep = key;
        steps.put(key, new Step(key, StepStatus.RUNNING, null));
    }

    public synchronized void complete(StepKey key, StepStatus outcome, String detail) {
        steps.put(key, new Step(key, outcome, detail));
        if (key == currentStep) {
            currentStep = null;
        }
    }

    public void done(StepKey key, String detail) {
        complete(key, StepStatus.DONE, detail);
    }

    public synchronized void backupId(String value) {
        backupId = value;
    }

    public synchronized void report(Report value) {
        report = value;
    }

    public synchronized void succeed() {
        status = JobStatus.SUCCEEDED;
        finishedAt = clock.instant();
        currentStep = null;
        steps.replaceAll((key, step) -> step.status() == StepStatus.PENDING
                ? new Step(key, StepStatus.SKIPPED, step.detail()) : step);
    }

    public synchronized void fail(BackupErrorCode code, String message) {
        status = JobStatus.FAILED;
        finishedAt = clock.instant();
        errorCode = code;
        error = message;
        if (currentStep != null) {
            steps.put(currentStep, new Step(currentStep, StepStatus.FAILED, message));
            currentStep = null;
        }
    }

    public synchronized boolean finished() {
        return status == JobStatus.SUCCEEDED || status == JobStatus.FAILED;
    }

    synchronized int progress() {
        if (status == JobStatus.SUCCEEDED) {
            return 100;
        }
        long settled = steps.values().stream()
                .filter(step -> step.status() != StepStatus.PENDING && step.status() != StepStatus.RUNNING)
                .count();
        return (int) Math.min(99, settled * 100 / Math.max(1, steps.size()));
    }

    public synchronized BackupApi.Job view() {
        return new BackupApi.Job(id, type, status, createdAt, startedAt, finishedAt, requestedBy, progress(),
                currentStep, new ArrayList<>(steps.values()), error, errorCode, backupId, report);
    }
}
