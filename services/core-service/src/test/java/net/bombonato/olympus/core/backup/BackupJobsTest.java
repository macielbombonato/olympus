package net.bombonato.olympus.core.backup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

import net.bombonato.olympus.common.backup.BackupErrorCode;
import net.bombonato.olympus.common.backup.BackupException;
import net.bombonato.olympus.common.backup.DumpWriter;
import net.bombonato.olympus.core.backup.BackupApi.JobStatus;
import net.bombonato.olympus.core.backup.BackupApi.JobType;
import net.bombonato.olympus.core.backup.BackupApi.StepKey;
import net.bombonato.olympus.core.backup.BackupApi.StepStatus;

class BackupJobsTest {

    private final BackupStorageTest.MutableClock clock =
            new BackupStorageTest.MutableClock(Instant.parse("2026-11-21T12:00:00Z"));

    private static void await(BackupJob job) throws InterruptedException {
        for (int i = 0; i < 500 && !job.finished(); i++) {
            Thread.sleep(10);
        }
        assertThat(job.finished()).isTrue();
    }

    @Test
    void runsOneJobAtATimeInTheBackground() throws Exception {
        BackupJobs jobs = new BackupJobs(clock, 10);
        CountDownLatch release = new CountDownLatch(1);
        BackupJob running = jobs.submit(JobType.EXPORT, "ada", job -> {
            job.begin(StepKey.PREPARE);
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            job.done(StepKey.PREPARE, "ok");
        });

        assertThat(jobs.busy()).isTrue();
        assertThatThrownBy(() -> jobs.submit(JobType.RESTORE, "ada", job -> { }))
                .isInstanceOfSatisfying(BackupException.class, ex -> assertThat(ex.code()).isEqualTo(BackupErrorCode.BUSY));
        release.countDown();
        await(running);

        BackupApi.Job view = running.view();
        assertThat(view.status()).isEqualTo(JobStatus.SUCCEEDED);
        assertThat(view.progress()).isEqualTo(100);
        assertThat(view.requestedBy()).isEqualTo("ada");
        assertThat(view.steps()).filteredOn(s -> s.key() == StepKey.PREPARE).singleElement()
                .satisfies(s -> assertThat(s.status()).isEqualTo(StepStatus.DONE));
        assertThat(view.steps()).filteredOn(s -> s.key() == StepKey.FINALIZE).singleElement()
                .satisfies(s -> assertThat(s.status()).isEqualTo(StepStatus.SKIPPED));
        for (int i = 0; i < 500 && jobs.busy(); i++) {
            Thread.sleep(10);
        }
        assertThat(jobs.busy()).isFalse();
        assertThat(jobs.find(running.id())).contains(running);
        assertThat(jobs.find("nope")).isEmpty();
        jobs.shutdown();
    }

    @Test
    void failuresAreRecordedOnTheJobAndTheCurrentStep() {
        BackupJobs jobs = new BackupJobs(clock, 10);

        BackupJob coded = jobs.runNow(JobType.RESTORE, "ada", job -> {
            job.begin(StepKey.EXTRACT);
            throw new BackupException(BackupErrorCode.WRONG_PASSWORD, "Wrong backup password");
        });
        BackupJob unexpected = jobs.runNow(JobType.VALIDATE, "ada", job -> {
            throw new IllegalStateException("secret detail");
        });

        assertThat(coded.view().errorCode()).isEqualTo(BackupErrorCode.WRONG_PASSWORD);
        assertThat(coded.view().steps().get(0).status()).isEqualTo(StepStatus.FAILED);
        assertThat(coded.view().progress()).isLessThan(100);
        assertThat(unexpected.view().errorCode()).isEqualTo(BackupErrorCode.INTERNAL);
        assertThat(unexpected.view().error()).doesNotContain("secret detail").contains("IllegalStateException");
        assertThat(jobs.recent()).containsExactly(unexpected, coded);
    }

    @Test
    void jobsThatFinishThemselvesAreLeftAlone() {
        BackupJobs jobs = new BackupJobs(clock, 10);
        BackupJob job = jobs.runNow(JobType.EXPORT, "ada", j -> j.fail(BackupErrorCode.CORRUPTED, "x"));
        assertThat(job.status()).isEqualTo(JobStatus.FAILED);
    }

    @Test
    void rateLimitPerUserAndHistoryCap() {
        BackupJobs jobs = new BackupJobs(clock, 2);
        jobs.runNow(JobType.EXPORT, "ada", j -> { });
        jobs.runNow(JobType.EXPORT, "ada", j -> { });
        assertThatThrownBy(() -> jobs.runNow(JobType.EXPORT, "ada", j -> { }))
                .isInstanceOf(BackupJobs.RateLimitedException.class);
        jobs.runNow(JobType.EXPORT, null, j -> { });

        clock.now = clock.now.plus(Duration.ofHours(2));
        jobs.runNow(JobType.EXPORT, "ada", j -> { });

        BackupJobs many = new BackupJobs(clock, 100);
        for (int i = 0; i < BackupJobs.HISTORY + 5; i++) {
            many.runNow(JobType.VALIDATE, "u", j -> { });
        }
        assertThat(many.recent()).hasSize(BackupJobs.HISTORY);
    }

    @Test
    void stepsPerJobType() {
        assertThat(BackupJob.stepsFor(JobType.EXPORT)).first().isEqualTo(StepKey.PREPARE);
        assertThat(BackupJob.stepsFor(JobType.VALIDATE)).containsExactly(StepKey.EXTRACT, StepKey.VERIFY,
                StepKey.VALIDATE);
        assertThat(BackupJob.stepsFor(JobType.RESTORE)).endsWith(StepKey.REFRESH, StepKey.HEALTH);

        BackupJob job = new BackupJob("id", JobType.VALIDATE, "u", Clock.systemUTC());
        job.begin(StepKey.EXTRACT);
        job.complete(StepKey.VERIFY, StepStatus.WARNING, "w");
        assertThat(job.view().currentStep()).isEqualTo(StepKey.EXTRACT);
        job.done(StepKey.EXTRACT, null);
        job.backupId("b");
        job.fail(BackupErrorCode.CORRUPTED, "bad");
        assertThat(job.view().currentStep()).isNull();
        assertThat(job.view().backupId()).isEqualTo("b");
        assertThat(job.type()).isEqualTo(JobType.VALIDATE);
    }

    @Test
    void downloadTicketsAreSingleUseAndShortLived() {
        DownloadTickets tickets = new DownloadTickets(clock, Duration.ofMinutes(2));
        BackupService.Actor actor = new BackupService.Actor("1", "ada", "default");

        DownloadTickets.Issued issued = tickets.issue("b1", actor);
        assertThat(issued.expiresAt()).isEqualTo(clock.now.plus(Duration.ofMinutes(2)));
        assertThat(tickets.consume(issued.token(), "b2")).isEmpty();
        DownloadTickets.Issued second = tickets.issue("b1", actor);
        assertThat(tickets.consume(second.token(), "b1")).get().extracting(DownloadTickets.Ticket::actor)
                .isEqualTo(actor);
        assertThat(tickets.consume(second.token(), "b1")).isEmpty();
        assertThat(tickets.consume(null, "b1")).isEmpty();
        assertThat(tickets.consume("", "b1")).isEmpty();

        DownloadTickets.Issued expired = tickets.issue("b1", actor);
        clock.now = clock.now.plus(Duration.ofMinutes(3));
        assertThat(tickets.consume(expired.token(), "b1")).isEmpty();
    }

    @Test
    void ticketFloodIsRefused() {
        DownloadTickets tickets = new DownloadTickets(clock, Duration.ofMinutes(2));
        for (int i = 0; i < DownloadTickets.MAX_OPEN; i++) {
            tickets.issue("b", BackupService.Actor.AUTOMATION);
        }
        assertThatThrownBy(() -> tickets.issue("b", BackupService.Actor.AUTOMATION))
                .isInstanceOf(IllegalStateException.class);
        clock.now = clock.now.plus(Duration.ofMinutes(5));
        assertThat(tickets.issue("b", BackupService.Actor.AUTOMATION).token()).isNotBlank();
    }

    @Test
    void dumpCaptureReadsHeaderAndEndMarker() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        ByteArrayOutputStream sink = new ByteArrayOutputStream();
        DumpCapture capture = new DumpCapture(sink);
        DumpWriter writer = new DumpWriter(capture, mapper);
        writer.header("auth", "3", Instant.EPOCH, Map.of());
        writer.beginTable("t", List.of("a"));
        for (int i = 0; i < 1000; i++) {
            writer.row(new String[] {"value-" + i});
        }
        writer.endTable("t", 1000);
        writer.end(1, 1000);
        capture.write('\n');
        capture.close();

        DumpCapture.Summary summary = capture.summary("auth", mapper);

        assertThat(summary).isEqualTo(new DumpCapture.Summary("auth", "3", 1, 1000));
        assertThat(sink.size()).isGreaterThan(DumpCapture.TAIL);
        assertThatThrownBy(() -> capture.summary("core", mapper)).isInstanceOfSatisfying(BackupException.class,
                ex -> assertThat(ex.code()).isEqualTo(BackupErrorCode.INVALID_DUMP));
    }

    @Test
    void interruptedDumpsAreRejected() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        DumpCapture truncated = new DumpCapture(new ByteArrayOutputStream());
        new DumpWriter(truncated, mapper).header("auth", "3", Instant.EPOCH, Map.of());
        truncated.write("[\"half".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> truncated.summary("auth", mapper)).isInstanceOfSatisfying(BackupException.class,
                ex -> assertThat(ex.code()).isEqualTo(BackupErrorCode.SERVICE_UNAVAILABLE));

        DumpCapture notEnd = new DumpCapture(new ByteArrayOutputStream());
        new DumpWriter(notEnd, mapper).header("auth", "3", Instant.EPOCH, Map.of());
        assertThatThrownBy(() -> notEnd.summary("auth", mapper)).isInstanceOfSatisfying(BackupException.class,
                ex -> assertThat(ex.code()).isEqualTo(BackupErrorCode.SERVICE_UNAVAILABLE));

        DumpCapture empty = new DumpCapture(new ByteArrayOutputStream());
        assertThatThrownBy(() -> empty.summary("auth", mapper)).isInstanceOf(BackupException.class);

        DumpCapture hugeHeader = new DumpCapture(new ByteArrayOutputStream());
        hugeHeader.write(new byte[DumpCapture.MAX_HEADER + 10]);
        assertThatThrownBy(() -> hugeHeader.summary("auth", mapper)).isInstanceOf(BackupException.class);
    }
}
