package net.bombonato.olympus.core.backup;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipInputStream;

import net.bombonato.olympus.common.backup.BackupErrorCode;
import net.bombonato.olympus.common.backup.BackupException;

/**
 * Extracts a backup zip into a work directory, refusing anything unsafe: entry names outside the known layout,
 * {@code ..}/absolute paths (zip-slip), duplicates, too many entries and too many extracted bytes (zip-bomb).
 * Every entry is hashed while it is written so the manifest checksums can be verified without re-reading.
 */
public final class BackupArchiveExtractor {

    static final Pattern SERVICE_ENTRY = Pattern.compile("^services/[a-z][a-z0-9-]{0,39}\\.ndjson$");
    static final Pattern MODULE_ENTRY = Pattern.compile("^modules/[a-z][a-z0-9-]{1,39}\\.bin$");
    static final Pattern FILE_SEGMENT = Pattern.compile("^[A-Za-z0-9._-]{1,255}$");
    static final int MAX_NAME_LENGTH = 1024;
    static final int MAX_FILE_DEPTH = 16;

    /** One extracted entry, with what was actually written. */
    public record Extracted(String name, Path path, long size, String sha256) {
    }

    private final long maxBytes;
    private final int maxEntries;

    public BackupArchiveExtractor(long maxBytes, int maxEntries) {
        this.maxBytes = maxBytes;
        this.maxEntries = maxEntries;
    }

    public Map<String, Extracted> extract(InputStream in, Path target) throws IOException {
        Path root = target.toAbsolutePath().normalize();
        Files.createDirectories(root);
        Map<String, Extracted> extracted = new LinkedHashMap<>();
        long total = 0;
        try (ZipInputStream zip = new ZipInputStream(in)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName();
                if (entry.isDirectory()) {
                    continue;
                }
                checkName(name);
                if (extracted.containsKey(name)) {
                    throw new BackupException(BackupErrorCode.UNSAFE_ENTRY, "Duplicate archive entry: " + name);
                }
                if (extracted.size() >= maxEntries) {
                    throw new BackupException(BackupErrorCode.TOO_LARGE, "Backup has too many entries");
                }
                Path path = root.resolve(name).normalize();
                if (!path.startsWith(root) || path.equals(root)) {
                    throw new BackupException(BackupErrorCode.UNSAFE_ENTRY, "Unsafe archive entry: " + name);
                }
                Files.createDirectories(path.getParent());
                MessageDigest digest = BackupArchiveWriter.sha256();
                long size = 0;
                byte[] buffer = new byte[64 * 1024];
                try (OutputStream out = Files.newOutputStream(path)) {
                    int n;
                    while ((n = zip.read(buffer)) > 0) {
                        size += n;
                        total += n;
                        if (total > maxBytes) {
                            throw new BackupException(BackupErrorCode.TOO_LARGE,
                                    "Backup expands beyond the configured limit");
                        }
                        digest.update(buffer, 0, n);
                        out.write(buffer, 0, n);
                    }
                }
                extracted.put(name, new Extracted(name, path, size, HexFormat.of().formatHex(digest.digest())));
            }
            // read to the end so an encrypted stream authenticates its final segment too
            in.transferTo(OutputStream.nullOutputStream());
        } catch (ZipException | EOFException ex) {
            throw new BackupException(BackupErrorCode.CORRUPTED, "Backup file is truncated or not a valid zip archive");
        }
        if (extracted.isEmpty()) {
            throw new BackupException(BackupErrorCode.CORRUPTED, "Backup file is empty or not a zip archive");
        }
        return extracted;
    }

    static void checkName(String name) {
        if (name == null || name.isEmpty() || name.length() > MAX_NAME_LENGTH || name.indexOf('\\') >= 0
                || name.startsWith("/") || name.indexOf('\0') >= 0) {
            throw new BackupException(BackupErrorCode.UNSAFE_ENTRY, "Unsafe archive entry name");
        }
        if (name.equals(BackupManifest.ENTRY_NAME) || SERVICE_ENTRY.matcher(name).matches()
                || MODULE_ENTRY.matcher(name).matches()) {
            return;
        }
        if (name.startsWith("files/")) {
            String[] segments = name.substring("files/".length()).split("/", -1);
            if (segments.length > MAX_FILE_DEPTH) {
                throw new BackupException(BackupErrorCode.UNSAFE_ENTRY, "Archive entry is nested too deeply");
            }
            for (String segment : segments) {
                if (!FILE_SEGMENT.matcher(segment).matches() || segment.equals(".") || segment.equals("..")) {
                    throw new BackupException(BackupErrorCode.UNSAFE_ENTRY, "Unsafe archive entry: " + safe(name));
                }
            }
            return;
        }
        throw new BackupException(BackupErrorCode.UNSAFE_ENTRY, "Unexpected archive entry: " + safe(name));
    }

    private static String safe(String name) {
        String printable = name.replaceAll("[^\\x20-\\x7e]", "?");
        return printable.length() > 120 ? printable.substring(0, 120) + "…" : printable;
    }
}
