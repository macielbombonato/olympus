package net.bombonato.olympus.core.backup;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.ObjectMapper;

import net.bombonato.olympus.common.backup.BackupErrorCode;
import net.bombonato.olympus.common.backup.BackupException;

/**
 * Backup files on the core-service volume: {@code backups/} (finished archives + JSON sidecars),
 * {@code uploads/} (archives sent by the browser, waiting to be validated/restored) and {@code work/}
 * (temporary extraction directories). Ids are validated against strict patterns before touching the disk.
 */
public class BackupStorage {

    private static final Logger log = LoggerFactory.getLogger(BackupStorage.class);
    static final Pattern BACKUP_ID = Pattern.compile("^olympus-backup-\\d{8}T\\d{6}Z-[0-9a-f]{6}$");
    static final Pattern UPLOAD_ID = Pattern.compile("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$");
    static final String ZIP = ".zip";
    static final String ENCRYPTED = ".zip.enc";
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")
            .withZone(ZoneOffset.UTC);

    /** A finished backup and its metadata. */
    public record Stored(BackupApi.BackupFile meta, Path path) {
    }

    /** An uploaded archive and its metadata. */
    public record StoredUpload(BackupApi.Upload meta, Path path) {
    }

    private final Path base;
    private final Path backups;
    private final Path uploads;
    private final Path work;
    private final ObjectMapper mapper;
    private final Clock clock;
    /** Why the directory is unusable, or null when ready. Never fails startup: only the backup feature is off. */
    private volatile String problem;

    public BackupStorage(Path root, Path filesDir, ObjectMapper mapper, Clock clock) {
        this.base = root.toAbsolutePath().normalize();
        Path files = filesDir.toAbsolutePath().normalize();
        if (base.startsWith(files) || files.startsWith(base)) {
            throw new IllegalStateException("olympus.backup.dir (" + base + ") must not overlap the uploaded files "
                    + "directory core.files-dir (" + files + "): set OLYMPUS_BACKUPS_DIR to a separate volume");
        }
        this.backups = base.resolve("backups");
        this.uploads = base.resolve("uploads");
        this.work = base.resolve("work");
        this.mapper = mapper;
        this.clock = clock;
        prepare();
    }

    /** Creates the {@code backups/ uploads/ work/} layout; retried on use so fixing the volume needs no restart. */
    private synchronized boolean prepare() {
        try {
            for (Path dir : List.of(backups, uploads, work)) {
                Files.createDirectories(dir);
                if (!Files.isWritable(dir)) {
                    throw new AccessDeniedException(dir.toString(), null, "not writable");
                }
            }
            cleanStale();
        } catch (IOException ex) {
            String reason = ex.getClass().getSimpleName() + ": " + ex.getMessage();
            if (!reason.equals(problem)) {
                log.warn("Backup/restore DISABLED: cannot prepare the backup directory {} (olympus.backup.dir / "
                        + "OLYMPUS_BACKUPS_DIR) - {}. The rest of core-service keeps working. Make the directory "
                        + "writable by the service user (uid 1000): the Docker image creates it owned by olympus, so "
                        + "chown or recreate a named volume created by an older image; on Kubernetes keep fsGroup: "
                        + "1000 on the pod. It is retried on the next backup request.", base, reason);
            }
            problem = reason;
            return false;
        }
        if (problem != null) {
            log.info("Backup directory {} is ready again: backup/restore re-enabled", base);
            problem = null;
        }
        return true;
    }

    /** True when the directory is usable (re-checks a previous failure). */
    public boolean available() {
        return problem == null || prepare();
    }

    /** Reason the backup directory is unusable, empty when it is ready. */
    public Optional<String> problem() {
        return available() ? Optional.empty() : Optional.ofNullable(problem);
    }

    public Path root() {
        return base;
    }

    private void ensureReady() {
        if (!available()) {
            throw new BackupException(BackupErrorCode.STORAGE_UNAVAILABLE,
                    "The backup directory on the server is not writable (" + problem + ")");
        }
    }

    private void cleanStale() throws IOException {
        try (Stream<Path> parts = Files.list(backups)) {
            for (Path part : parts.filter(p -> p.getFileName().toString().endsWith(".part")).toList()) {
                Files.deleteIfExists(part);
            }
        }
        try (Stream<Path> dirs = Files.list(work)) {
            for (Path dir : dirs.toList()) {
                deleteTree(dir);
            }
        }
    }

    public String newBackupId() {
        int suffix = ThreadLocalRandom.current().nextInt(0x1000000);
        return "olympus-backup-" + STAMP.format(clock.instant()) + "-" + String.format("%06x", suffix);
    }

    public Path partFile(String id) {
        ensureReady();
        return backups.resolve(validBackupId(id) + ".part");
    }

    /** Moves a finished part file into place and writes its sidecar. */
    public Stored publish(String id, boolean encrypted, BackupApi.BackupFile meta) throws IOException {
        Path target = backups.resolve(id + (encrypted ? ENCRYPTED : ZIP));
        Files.move(partFile(id), target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        BackupApi.BackupFile withSize = new BackupApi.BackupFile(meta.id(), target.getFileName().toString(),
                Files.size(target), meta.createdAt(), meta.createdBy(), encrypted, meta.platformVersion(),
                meta.formatVersion(), meta.includesFiles(), meta.modulesIncluded(), meta.modulesSkipped(),
                meta.warnings());
        mapper.writeValue(backups.resolve(id + ".json").toFile(), withSize);
        return new Stored(withSize, target);
    }

    public List<BackupApi.BackupFile> list() {
        ensureReady();
        List<BackupApi.BackupFile> result = new ArrayList<>();
        try (DirectoryStream<Path> sidecars = Files.newDirectoryStream(backups, "*.json")) {
            for (Path sidecar : sidecars) {
                String id = sidecar.getFileName().toString().replaceFirst("\\.json$", "");
                if (BACKUP_ID.matcher(id).matches()) {
                    find(id).ifPresent(stored -> result.add(stored.meta()));
                }
            }
        } catch (IOException ex) {
            throw new UncheckedIOException("Cannot list backups", ex);
        }
        result.sort(Comparator.comparing(BackupApi.BackupFile::createdAt).reversed());
        return result;
    }

    public Optional<Stored> find(String id) {
        ensureReady();
        if (id == null || !BACKUP_ID.matcher(id).matches()) {
            return Optional.empty();
        }
        Path sidecar = backups.resolve(id + ".json");
        if (!Files.isRegularFile(sidecar)) {
            return Optional.empty();
        }
        try {
            BackupApi.BackupFile meta = mapper.readValue(sidecar.toFile(), BackupApi.BackupFile.class);
            Path file = backups.resolve(id + (meta.encrypted() ? ENCRYPTED : ZIP));
            return Files.isRegularFile(file) ? Optional.of(new Stored(meta, file)) : Optional.empty();
        } catch (IOException ex) {
            log.warn("Unreadable backup sidecar {}", sidecar.getFileName());
            return Optional.empty();
        }
    }

    public boolean delete(String id) {
        ensureReady();
        if (id == null || !BACKUP_ID.matcher(id).matches()) {
            return false;
        }
        try {
            boolean any = Files.deleteIfExists(backups.resolve(id + ZIP));
            any |= Files.deleteIfExists(backups.resolve(id + ENCRYPTED));
            any |= Files.deleteIfExists(backups.resolve(id + ".json"));
            return any;
        } catch (IOException ex) {
            throw new UncheckedIOException("Cannot delete backup", ex);
        }
    }

    /** Keeps at most {@code count} backups and none older than {@code days}; returns the deleted ids. */
    public List<String> applyRetention(int count, int days) {
        List<String> deleted = new ArrayList<>();
        Instant cutoff = clock.instant().minus(Duration.ofDays(Math.max(1, days)));
        List<BackupApi.BackupFile> all = list();
        for (int i = 0; i < all.size(); i++) {
            BackupApi.BackupFile file = all.get(i);
            if (i >= Math.max(1, count) || file.createdAt().isBefore(cutoff)) {
                delete(file.id());
                deleted.add(file.id());
            }
        }
        return deleted;
    }

    /** Streams an upload to disk, enforcing the size limit while reading. */
    public StoredUpload saveUpload(InputStream body, String fileName, long maxBytes) throws IOException {
        ensureReady();
        String id = UUID.randomUUID().toString();
        Path target = uploads.resolve(id + ".bin");
        long size = 0;
        byte[] head = new byte[BackupCrypto.MAGIC.length];
        int headLength = 0;
        byte[] buffer = new byte[64 * 1024];
        try (OutputStream out = Files.newOutputStream(target)) {
            int n;
            while ((n = body.read(buffer)) > 0) {
                size += n;
                if (size > maxBytes) {
                    throw new BackupException(BackupErrorCode.TOO_LARGE, "Backup file exceeds the upload limit");
                }
                if (headLength < head.length) {
                    int take = Math.min(n, head.length - headLength);
                    System.arraycopy(buffer, 0, head, headLength, take);
                    headLength += take;
                }
                out.write(buffer, 0, n);
            }
        } catch (IOException | RuntimeException ex) {
            Files.deleteIfExists(target);
            throw ex;
        }
        if (size == 0) {
            Files.deleteIfExists(target);
            throw new BackupException(BackupErrorCode.CORRUPTED, "The uploaded file is empty");
        }
        BackupApi.Upload meta = new BackupApi.Upload(id, displayName(fileName), size, BackupCrypto.isEncrypted(head),
                clock.instant());
        mapper.writeValue(uploads.resolve(id + ".json").toFile(), meta);
        return new StoredUpload(meta, target);
    }

    public Optional<StoredUpload> findUpload(String id) {
        ensureReady();
        if (id == null || !UPLOAD_ID.matcher(id).matches()) {
            return Optional.empty();
        }
        Path file = uploads.resolve(id + ".bin");
        Path sidecar = uploads.resolve(id + ".json");
        if (!Files.isRegularFile(file) || !Files.isRegularFile(sidecar)) {
            return Optional.empty();
        }
        try {
            return Optional.of(new StoredUpload(mapper.readValue(sidecar.toFile(), BackupApi.Upload.class), file));
        } catch (IOException ex) {
            log.warn("Unreadable upload sidecar {}", sidecar.getFileName());
            return Optional.empty();
        }
    }

    public boolean deleteUpload(String id) {
        ensureReady();
        if (id == null || !UPLOAD_ID.matcher(id).matches()) {
            return false;
        }
        try {
            boolean any = Files.deleteIfExists(uploads.resolve(id + ".bin"));
            any |= Files.deleteIfExists(uploads.resolve(id + ".json"));
            return any;
        } catch (IOException ex) {
            throw new UncheckedIOException("Cannot delete upload", ex);
        }
    }

    /** Removes uploads older than {@code ttl}. */
    public int purgeUploads(Duration ttl) {
        ensureReady();
        Instant cutoff = clock.instant().minus(ttl);
        int purged = 0;
        try (DirectoryStream<Path> files = Files.newDirectoryStream(uploads, "*.bin")) {
            for (Path file : files) {
                String id = file.getFileName().toString().replaceFirst("\\.bin$", "");
                if (Files.getLastModifiedTime(file).toInstant().isBefore(cutoff) && deleteUpload(id)) {
                    purged++;
                }
            }
        } catch (IOException ex) {
            throw new UncheckedIOException("Cannot purge uploads", ex);
        }
        return purged;
    }

    public Path newWorkDir() throws IOException {
        ensureReady();
        return Files.createDirectory(work.resolve(UUID.randomUUID().toString()));
    }

    public static void deleteTree(Path root) {
        if (root == null || !Files.exists(root)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        } catch (IOException ex) {
            log.warn("Could not fully delete temporary directory {}", root.getFileName());
        }
    }

    static String validBackupId(String id) {
        if (id == null || !BACKUP_ID.matcher(id).matches()) {
            throw new IllegalArgumentException("Invalid backup id");
        }
        return id;
    }

    static String displayName(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            return "backup.zip";
        }
        String name = fileName.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).replaceAll("[^A-Za-z0-9._ ()-]", "_").strip();
        if (name.isEmpty()) {
            return "backup.zip";
        }
        return name.length() > 200 ? name.substring(0, 200) : name;
    }
}
