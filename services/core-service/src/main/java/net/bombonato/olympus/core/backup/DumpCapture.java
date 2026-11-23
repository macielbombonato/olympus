package net.bombonato.olympus.core.backup;

import java.io.ByteArrayOutputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import net.bombonato.olympus.common.backup.BackupErrorCode;
import net.bombonato.olympus.common.backup.BackupException;
import net.bombonato.olympus.common.backup.DumpWriter;

/**
 * Passes a service dump through while keeping only its first line (header) and last bytes (end marker), so the
 * manifest can record the schema version and counts, and an interrupted dump is rejected instead of archived.
 * Row content is never inspected.
 */
final class DumpCapture extends FilterOutputStream {

    static final int MAX_HEADER = 64 * 1024;
    static final int TAIL = 4096;

    /** What the archive needs to know about one dump. */
    record Summary(String service, String schemaVersion, long tables, long rows) {
    }

    private final ByteArrayOutputStream header = new ByteArrayOutputStream();
    private final byte[] tail = new byte[TAIL];
    private boolean headerDone;
    private long written;

    DumpCapture(OutputStream out) {
        super(out);
    }

    @Override
    public void write(int b) throws IOException {
        write(new byte[] {(byte) b}, 0, 1);
    }

    @Override
    public void write(byte[] b, int off, int len) throws IOException {
        out.write(b, off, len);
        for (int i = 0; i < len && !headerDone; i++) {
            if (b[off + i] == '\n' || header.size() >= MAX_HEADER) {
                headerDone = true;
            } else {
                header.write(b[off + i]);
            }
        }
        for (int i = Math.max(0, len - TAIL); i < len; i++) {
            tail[(int) (written + i) % TAIL] = b[off + i];
        }
        written += len;
    }

    @Override
    public void close() {
        // the archive entry is owned by the caller
    }

    Summary summary(String expectedService, ObjectMapper mapper) {
        JsonNode head = parse(header.toString(StandardCharsets.UTF_8), mapper, expectedService);
        if (!"header".equals(head.path("type").asText()) || !DumpWriter.FORMAT.equals(head.path("format").asText())
                || !expectedService.equals(head.path("service").asText())) {
            throw new BackupException(BackupErrorCode.INVALID_DUMP,
                    "Unexpected dump header from " + expectedService);
        }
        JsonNode end = parse(lastLine(), mapper, expectedService);
        if (!"end".equals(end.path("type").asText())) {
            throw new BackupException(BackupErrorCode.SERVICE_UNAVAILABLE,
                    "The dump of " + expectedService + " ended before completion");
        }
        return new Summary(expectedService, head.path("schemaVersion").asText(null), end.path("tables").asLong(),
                end.path("rows").asLong());
    }

    private String lastLine() {
        int size = (int) Math.min(written, TAIL);
        byte[] ordered = new byte[size];
        for (int i = 0; i < size; i++) {
            ordered[i] = tail[(int) ((written - size + i) % TAIL)];
        }
        String text = new String(ordered, StandardCharsets.UTF_8).stripTrailing();
        return text.substring(text.lastIndexOf('\n') + 1);
    }

    private static JsonNode parse(String line, ObjectMapper mapper, String service) {
        try {
            return mapper.readTree(line);
        } catch (IOException ex) {
            throw new BackupException(BackupErrorCode.SERVICE_UNAVAILABLE,
                    "The dump of " + service + " is incomplete or malformed");
        }
    }
}
