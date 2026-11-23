package net.bombonato.olympus.core.backup;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.annotation.PreDestroy;
import net.bombonato.olympus.common.backup.BackupErrorCode;
import net.bombonato.olympus.common.backup.BackupException;
import net.bombonato.olympus.core.backup.BackupApi.JobType;

/**
 * In-memory registry of backup jobs. Only one job runs at a time (an export and a restore must never overlap),
 * each user may start a bounded number of jobs per hour, and the most recent jobs are kept for the UI.
 * Jobs do not survive a restart of core-service: the backup files and their sidecars do.
 */
public class BackupJobs {

    private static final Logger log = LoggerFactory.getLogger(BackupJobs.class);
    static final int HISTORY = 20;
    private static final Duration WINDOW = Duration.ofHours(1);

    private final Clock clock;
    private final int jobsPerHour;
    private final ExecutorService executor;
    private final Deque<BackupJob> history = new ArrayDeque<>();
    private final Map<String, Deque<Instant>> starts = new ConcurrentHashMap<>();
    private BackupJob running;

    public BackupJobs(Clock clock, int jobsPerHour) {
        this(clock, jobsPerHour, Executors.newVirtualThreadPerTaskExecutor());
    }

    BackupJobs(Clock clock, int jobsPerHour, ExecutorService executor) {
        this.clock = clock;
        this.jobsPerHour = jobsPerHour;
        this.executor = executor;
    }

    /** Registers a job and runs it in the background; throws BUSY when another job is running. */
    public BackupJob submit(JobType type, String requestedBy, Consumer<BackupJob> work) {
        BackupJob job = reserve(type, requestedBy);
        executor.execute(() -> run(job, work));
        return job;
    }

    /** Registers a job and runs it on the calling thread (automation endpoint). */
    public BackupJob runNow(JobType type, String requestedBy, Consumer<BackupJob> work) {
        BackupJob job = reserve(type, requestedBy);
        run(job, work);
        return job;
    }

    private synchronized BackupJob reserve(JobType type, String requestedBy) {
        if (running != null) {
            throw new BackupException(BackupErrorCode.BUSY, "Another backup or restore job is already running");
        }
        checkRate(requestedBy);
        BackupJob job = new BackupJob(UUID.randomUUID().toString(), type, requestedBy, clock);
        running = job;
        history.addFirst(job);
        while (history.size() > HISTORY) {
            history.removeLast();
        }
        return job;
    }

    private void checkRate(String requestedBy) {
        String key = requestedBy == null ? "" : requestedBy;
        Instant now = clock.instant();
        Deque<Instant> times = starts.computeIfAbsent(key, k -> new ArrayDeque<>());
        while (!times.isEmpty() && times.peekFirst().isBefore(now.minus(WINDOW))) {
            times.removeFirst();
        }
        if (times.size() >= jobsPerHour) {
            throw new RateLimitedException();
        }
        times.addLast(now);
    }

    private void run(BackupJob job, Consumer<BackupJob> work) {
        job.start();
        try {
            work.accept(job);
            if (!job.finished()) {
                job.succeed();
            }
        } catch (BackupException ex) {
            log.warn("Backup job {} ({}) failed: {} {}", job.id(), job.type(), ex.code(), ex.getMessage());
            job.fail(ex.code(), ex.getMessage());
        } catch (RuntimeException ex) {
            log.error("Backup job {} ({}) failed unexpectedly", job.id(), job.type(), ex);
            job.fail(BackupErrorCode.INTERNAL, "Unexpected error (" + ex.getClass().getSimpleName()
                    + "); see the core-service log");
        } finally {
            release(job);
        }
    }

    private synchronized void release(BackupJob job) {
        if (running == job) {
            running = null;
        }
    }

    public synchronized boolean busy() {
        return running != null;
    }

    public synchronized Optional<BackupJob> find(String id) {
        return history.stream().filter(job -> job.id().equals(id)).findFirst();
    }

    public synchronized List<BackupJob> recent() {
        return new ArrayList<>(history);
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdownNow();
    }

    /** Too many jobs started by the same user within the last hour (HTTP 429). */
    public static final class RateLimitedException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        RateLimitedException() {
            super("Too many backup jobs started recently; try again later");
        }
    }
}
