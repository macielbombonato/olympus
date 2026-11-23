package net.bombonato.olympus.core.backup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.Status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;

import net.bombonato.olympus.common.backup.BackupErrorCode;
import net.bombonato.olympus.common.backup.BackupException;

class BackupStorageTest {

    static final ObjectMapper MAPPER = JsonMapper.builder().findAndAddModules().build();

    @TempDir
    Path dir;

    /** A clock tests can move. */
    static final class MutableClock extends Clock {

        Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private final MutableClock clock = new MutableClock(Instant.parse("2026-11-21T12:00:00Z"));

    private BackupStorage storage() {
        return new BackupStorage(dir.resolve("backups"), dir.resolve("files"), MAPPER, clock);
    }

    private BackupStorage.Stored publish(BackupStorage storage, boolean encrypted) throws IOException {
        String id = storage.newBackupId();
        Files.writeString(storage.partFile(id), "zip-bytes");
        return storage.publish(id, encrypted, new BackupApi.BackupFile(id, id, 0, clock.instant(), "rootuser",
                encrypted, "1.0.0", 1, true, List.of("crm"), List.of(), List.of()));
    }

    @Test
    void publishListFindAndDelete() throws IOException {
        BackupStorage storage = storage();
        BackupStorage.Stored plain = publish(storage, false);
        clock.now = clock.now.plusSeconds(60);
        BackupStorage.Stored sealed = publish(storage, true);

        assertThat(plain.meta().id()).matches(BackupStorage.BACKUP_ID);
        assertThat(plain.meta().fileName()).endsWith(".zip");
        assertThat(sealed.meta().fileName()).endsWith(".zip.enc");
        assertThat(sealed.meta().sizeBytes()).isEqualTo(9);
        assertThat(storage.list()).extracting(BackupApi.BackupFile::id)
                .containsExactly(sealed.meta().id(), plain.meta().id());
        assertThat(storage.find(plain.meta().id())).get().extracting(BackupStorage.Stored::path)
                .isEqualTo(plain.path());

        assertThat(storage.delete(plain.meta().id())).isTrue();
        assertThat(storage.delete(plain.meta().id())).isFalse();
        assertThat(storage.find(plain.meta().id())).isEmpty();
        assertThat(storage.delete("../../etc/passwd")).isFalse();
        assertThat(storage.delete(null)).isFalse();
    }

    @Test
    void findRejectsInvalidIdsAndBrokenSidecars() throws IOException {
        BackupStorage storage = storage();
        BackupStorage.Stored stored = publish(storage, false);
        assertThat(storage.find(null)).isEmpty();
        assertThat(storage.find("olympus-backup-x")).isEmpty();
        assertThat(storage.find("olympus-backup-20260101T000000Z-abcdef")).isEmpty();

        Files.delete(stored.path());
        assertThat(storage.find(stored.meta().id())).isEmpty();
        Files.writeString(dir.resolve("backups/backups/" + stored.meta().id() + ".json"), "{broken");
        assertThat(storage.find(stored.meta().id())).isEmpty();
        Files.writeString(dir.resolve("backups/backups/not-a-backup.json"), "{}");
        assertThat(storage.list()).isEmpty();
        assertThatThrownBy(() -> storage.partFile("../x")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void retentionKeepsTheNewestWithinTheAgeLimit() throws IOException {
        BackupStorage storage = storage();
        String old = publish(storage, false).meta().id();
        clock.now = clock.now.plus(Duration.ofDays(10));
        String second = publish(storage, false).meta().id();
        clock.now = clock.now.plusSeconds(10);
        String third = publish(storage, false).meta().id();
        clock.now = clock.now.plusSeconds(10);
        String newest = publish(storage, false).meta().id();

        assertThat(storage.applyRetention(10, 5)).containsExactly(old);
        assertThat(storage.applyRetention(2, 30)).containsExactly(second);
        assertThat(storage.list()).extracting(BackupApi.BackupFile::id).containsExactly(newest, third);
        assertThat(storage.applyRetention(0, 0)).containsExactly(third);
    }

    @Test
    void uploadsAreStreamedWithALimitAndDetectEncryption() throws IOException {
        BackupStorage storage = storage();
        byte[] encrypted = "OLYBKENC-rest-of-file".getBytes(StandardCharsets.US_ASCII);

        BackupStorage.StoredUpload upload = storage.saveUpload(new ByteArrayInputStream(encrypted),
                "C:\\Users\\me\\olympus backup?.zip.enc", 100);

        assertThat(upload.meta().encrypted()).isTrue();
        assertThat(upload.meta().fileName()).isEqualTo("olympus backup_.zip.enc");
        assertThat(upload.meta().sizeBytes()).isEqualTo(encrypted.length);
        assertThat(storage.findUpload(upload.meta().uploadId())).isPresent();

        BackupStorage.StoredUpload plain = storage.saveUpload(new SlowStream("PK\u0003\u0004 zip".getBytes(
                StandardCharsets.ISO_8859_1)), null, 100);
        assertThat(plain.meta().encrypted()).isFalse();
        assertThat(plain.meta().fileName()).isEqualTo("backup.zip");

        assertThatThrownBy(() -> storage.saveUpload(new ByteArrayInputStream(new byte[200]), "x", 100))
                .isInstanceOfSatisfying(BackupException.class,
                        ex -> assertThat(ex.code()).isEqualTo(BackupErrorCode.TOO_LARGE));
        assertThatThrownBy(() -> storage.saveUpload(new ByteArrayInputStream(new byte[0]), "x", 100))
                .isInstanceOfSatisfying(BackupException.class,
                        ex -> assertThat(ex.code()).isEqualTo(BackupErrorCode.CORRUPTED));
        try (var files = Files.list(dir.resolve("backups/uploads"))) {
            assertThat(files.filter(p -> p.toString().endsWith(".bin")).count()).isEqualTo(2);
        }

        assertThat(storage.deleteUpload(plain.meta().uploadId())).isTrue();
        assertThat(storage.deleteUpload(plain.meta().uploadId())).isFalse();
        assertThat(storage.deleteUpload("../x")).isFalse();
        assertThat(storage.findUpload("nope")).isEmpty();
        assertThat(storage.findUpload(null)).isEmpty();
    }

    @Test
    void uploadSidecarProblems() throws IOException {
        BackupStorage storage = storage();
        BackupStorage.StoredUpload upload = storage.saveUpload(new ByteArrayInputStream(new byte[] {1}), "a", 10);
        String id = upload.meta().uploadId();
        Files.writeString(dir.resolve("backups/uploads/" + id + ".json"), "{broken");
        assertThat(storage.findUpload(id)).isEmpty();
        Files.delete(dir.resolve("backups/uploads/" + id + ".json"));
        assertThat(storage.findUpload(id)).isEmpty();
    }

    @Test
    void staleUploadsArePurged() throws IOException {
        BackupStorage storage = storage();
        BackupStorage.StoredUpload old = storage.saveUpload(new ByteArrayInputStream(new byte[] {1}), "a", 10);
        BackupStorage.StoredUpload fresh = storage.saveUpload(new ByteArrayInputStream(new byte[] {1}), "b", 10);
        Files.setLastModifiedTime(old.path(), FileTime.from(clock.instant().minus(Duration.ofDays(2))));
        Files.setLastModifiedTime(fresh.path(), FileTime.from(clock.instant()));

        assertThat(storage.purgeUploads(Duration.ofHours(24))).isEqualTo(1);
        assertThat(storage.findUpload(old.meta().uploadId())).isEmpty();
        assertThat(storage.findUpload(fresh.meta().uploadId())).isPresent();
    }

    @Test
    void startupCleansLeftoversAndRefusesOverlappingDirectories() throws IOException {
        BackupStorage first = storage();
        String id = first.newBackupId();
        Files.writeString(first.partFile(id), "partial");
        Path work = first.newWorkDir();
        Files.writeString(work.resolve("x"), "y");

        storage();

        assertThat(first.partFile(id)).doesNotExist();
        assertThat(work).doesNotExist();
        assertThatThrownBy(() -> new BackupStorage(dir.resolve("files/backups"), dir.resolve("files"), MAPPER, clock))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new BackupStorage(dir, dir.resolve("x"), MAPPER, clock))
                .isInstanceOf(IllegalStateException.class);
        BackupStorage.deleteTree(null);
        BackupStorage.deleteTree(dir.resolve("missing"));
    }

    @Test
    void anUnusableDirectoryDisablesBackupsWithoutFailingStartupAndRecovers() throws IOException {
        Path root = dir.resolve("blocked");
        Files.writeString(root, "a file where the directory should be");

        BackupStorage storage = new BackupStorage(root, dir.resolve("files"), MAPPER, clock);

        assertThat(storage.available()).isFalse();
        assertThat(storage.problem()).hasValueSatisfying(reason -> assertThat(reason).contains("blocked"));
        assertThat(storage.root()).isEqualTo(root.toAbsolutePath().normalize());
        List<ThrowingCallable> calls = List.of(storage::list,
                () -> storage.find("olympus-backup-20261121T120000Z-abcdef"), () -> storage.delete("x"),
                () -> storage.partFile("x"), storage::newWorkDir, () -> storage.findUpload("x"),
                () -> storage.deleteUpload("x"), () -> storage.purgeUploads(Duration.ofHours(1)),
                () -> storage.applyRetention(1, 1),
                () -> storage.saveUpload(new ByteArrayInputStream(new byte[] {1}), "b.zip", 10));
        for (ThrowingCallable call : calls) {
            assertThatThrownBy(call).isInstanceOfSatisfying(BackupException.class,
                    ex -> assertThat(ex.code()).isEqualTo(BackupErrorCode.STORAGE_UNAVAILABLE));
        }

        Files.delete(root);
        assertThat(storage.available()).isTrue();
        assertThat(storage.problem()).isEmpty();
        assertThat(storage.list()).isEmpty();
        assertThat(root.resolve("backups")).isDirectory();
    }

    @Test
    void aReadOnlyDirectoryIsReportedAsUnavailable() throws IOException {
        Path root = dir.resolve("ro");
        Files.createDirectories(root.resolve("backups"));
        Path backups = root.resolve("backups");
        Files.setPosixFilePermissions(backups, PosixFilePermissions.fromString("r-xr-xr-x"));
        try {
            assumeFalse(Files.isWritable(backups), "running as a user that ignores file permissions");
            BackupStorage storage = new BackupStorage(root, dir.resolve("files"), MAPPER, clock);
            assertThat(storage.problem()).hasValueSatisfying(reason -> assertThat(reason)
                    .startsWith("AccessDeniedException").contains("not writable"));
        } finally {
            Files.setPosixFilePermissions(backups, PosixFilePermissions.fromString("rwxr-xr-x"));
        }
    }

    @Test
    void healthIsDegradedWhileTheDirectoryIsUnusable() throws IOException {
        Path root = dir.resolve("blocked");
        Files.writeString(root, "x");
        BackupStorageHealthIndicator health = new BackupStorageHealthIndicator(
                new BackupStorage(root, dir.resolve("files"), MAPPER, clock));

        Health degraded = health.health();
        assertThat(degraded.getStatus()).isEqualTo(BackupStorageHealthIndicator.DEGRADED);
        assertThat(degraded.getDetails()).containsKeys("dir", "reason");

        Files.delete(root);
        Health up = health.health();
        assertThat(up.getStatus()).isEqualTo(Status.UP);
        assertThat(up.getDetails()).containsOnlyKeys("dir");
    }

    @Test
    void displayNamesAreSanitized() {
        assertThat(BackupStorage.displayName("  ")).isEqualTo("backup.zip");
        assertThat(BackupStorage.displayName("dir/")).isEqualTo("backup.zip");
        assertThat(BackupStorage.displayName("a".repeat(300))).hasSize(200);
        assertThat(BackupStorage.displayName("../../etc/<b>.zip")).isEqualTo("_b_.zip");
    }

    /** Returns one byte per read call. */
    private static final class SlowStream extends InputStream {

        private final byte[] data;
        private int position;

        SlowStream(byte[] data) {
            this.data = data;
        }

        @Override
        public int read() {
            return position < data.length ? data[position++] & 0xff : -1;
        }

        @Override
        public int read(byte[] b, int off, int len) {
            if (position >= data.length) {
                return -1;
            }
            b[off] = data[position++];
            return 1;
        }
    }
}
