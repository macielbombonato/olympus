package net.bombonato.olympus.core.backup;

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Streams entries into a backup zip, recording the size and SHA-256 of each one for the manifest. */
public final class BackupArchiveWriter implements AutoCloseable {

    /** Writes the body of one entry; the stream must not be closed by the writer. */
    @FunctionalInterface
    public interface EntryBody {
        void writeTo(OutputStream out) throws IOException;
    }

    private final ZipOutputStream zip;
    private final List<BackupManifest.Entry> entries = new ArrayList<>();
    private boolean closed;

    public BackupArchiveWriter(OutputStream out) {
        this.zip = new ZipOutputStream(out);
    }

    public BackupManifest.Entry add(String name, EntryBody body) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        DigestingStream digesting = new DigestingStream(zip);
        body.writeTo(digesting);
        zip.closeEntry();
        BackupManifest.Entry entry = new BackupManifest.Entry(name, digesting.count, digesting.hex());
        entries.add(entry);
        return entry;
    }

    public BackupManifest.Entry addFile(String name, Path file) throws IOException {
        return add(name, out -> {
            try (InputStream in = Files.newInputStream(file)) {
                in.transferTo(out);
            }
        });
    }

    /** Writes the manifest (not listed in its own entries) as the last entry. */
    public void finish(byte[] manifestJson) throws IOException {
        zip.putNextEntry(new ZipEntry(BackupManifest.ENTRY_NAME));
        zip.write(manifestJson);
        zip.closeEntry();
        zip.finish();
    }

    public List<BackupManifest.Entry> entries() {
        return List.copyOf(entries);
    }

    @Override
    public void close() throws IOException {
        if (!closed) {
            closed = true;
            zip.close();
        }
    }

    static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    /** Counts and hashes what passes through without closing the underlying zip entry. */
    private static final class DigestingStream extends FilterOutputStream {

        private final MessageDigest digest = sha256();
        private long count;

        DigestingStream(OutputStream out) {
            super(out);
        }

        @Override
        public void write(int b) throws IOException {
            out.write(b);
            digest.update((byte) b);
            count++;
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            out.write(b, off, len);
            digest.update(b, off, len);
            count += len;
        }

        @Override
        public void close() {
            // the zip entry is closed by the archive writer
        }

        String hex() {
            return HexFormat.of().formatHex(digest.digest());
        }
    }
}
