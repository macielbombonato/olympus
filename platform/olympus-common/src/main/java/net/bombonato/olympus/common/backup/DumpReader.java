package net.bombonato.olympus.common.backup;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Strict, streaming reader of the {@link DumpWriter} format. Structural problems (missing header, rows outside a
 * table, wrong column count, non-text values, row-count mismatch, truncation, trailing data, oversized lines) are
 * reported as {@link BackupErrorCode#INVALID_DUMP}. Error messages never echo row content.
 */
public final class DumpReader {

    public static final int DEFAULT_MAX_LINE_BYTES = 16 * 1024 * 1024;

    public sealed interface Event permits Header, TableStart, Row, TableEnd {
    }

    public record Header(String service, String schemaVersion, Map<String, String> meta) implements Event {
    }

    public record TableStart(String name, List<String> columns) implements Event {
    }

    public record Row(String[] values) implements Event {
    }

    public record TableEnd(String name, long rows) implements Event {
    }

    private enum State { START, BETWEEN, IN_TABLE, DONE }

    private final InputStream in;
    private final ObjectMapper mapper;
    private final int maxLineBytes;
    private final byte[] buffer = new byte[64 * 1024];
    private int position;
    private int limit;
    private long lineNumber;
    private State state = State.START;
    private TableStart table;
    private long tableRows;
    private long tables;
    private long totalRows;

    public DumpReader(InputStream in, ObjectMapper mapper) {
        this(in, mapper, DEFAULT_MAX_LINE_BYTES);
    }

    public DumpReader(InputStream in, ObjectMapper mapper, int maxLineBytes) {
        this.in = in;
        this.mapper = mapper;
        this.maxLineBytes = maxLineBytes;
    }

    /** Next event, or {@code null} once the end marker was read and verified (and nothing follows it). */
    public Event next() {
        if (state == State.DONE) {
            return null;
        }
        byte[] line = readLine();
        if (line == null) {
            throw BackupException.invalidDump("Dump is truncated (no end marker)");
        }
        JsonNode node = parse(line);
        if (state == State.IN_TABLE && node.isArray()) {
            return row(node);
        }
        if (!node.isObject()) {
            throw invalid("unexpected row outside a table");
        }
        String type = node.path("type").asText("");
        return switch (type) {
            case "header" -> header(node);
            case "table" -> tableStart(node);
            case "tableEnd" -> tableEnd(node);
            case "end" -> end(node);
            default -> throw invalid("unknown record type");
        };
    }

    private Header header(JsonNode node) {
        expect(State.START, "header");
        if (!DumpWriter.FORMAT.equals(node.path("format").asText())) {
            throw new BackupException(BackupErrorCode.UNSUPPORTED_FORMAT, "Not an Olympus service dump");
        }
        int version = node.path("formatVersion").asInt(-1);
        if (version != DumpWriter.FORMAT_VERSION) {
            throw new BackupException(BackupErrorCode.UNSUPPORTED_FORMAT,
                    "Unsupported service dump format version " + version);
        }
        Map<String, String> meta = new LinkedHashMap<>();
        node.path("meta").properties().forEach(e -> meta.put(e.getKey(), e.getValue().asText()));
        state = State.BETWEEN;
        return new Header(text(node, "service"), node.path("schemaVersion").asText(null), meta);
    }

    private TableStart tableStart(JsonNode node) {
        expect(State.BETWEEN, "table");
        JsonNode cols = node.path("columns");
        if (!cols.isArray() || cols.isEmpty()) {
            throw invalid("table without columns");
        }
        List<String> columns = new ArrayList<>(cols.size());
        for (JsonNode col : cols) {
            if (!col.isTextual() || col.asText().isBlank()) {
                throw invalid("invalid column name");
            }
            columns.add(col.asText());
        }
        if (columns.stream().distinct().count() != columns.size()) {
            throw invalid("duplicate column name");
        }
        table = new TableStart(text(node, "name"), List.copyOf(columns));
        tableRows = 0;
        state = State.IN_TABLE;
        return table;
    }

    private Row row(JsonNode node) {
        if (node.size() != table.columns().size()) {
            throw invalid("row has " + node.size() + " values, table " + table.name() + " declares "
                    + table.columns().size() + " columns");
        }
        String[] values = new String[node.size()];
        for (int i = 0; i < values.length; i++) {
            JsonNode value = node.get(i);
            if (value.isNull()) {
                values[i] = null;
            } else if (value.isTextual()) {
                values[i] = value.asText();
            } else {
                throw invalid("non-text value in table " + table.name());
            }
        }
        tableRows++;
        return new Row(values);
    }

    private TableEnd tableEnd(JsonNode node) {
        expect(State.IN_TABLE, "tableEnd");
        String name = text(node, "name");
        long rows = node.path("rows").asLong(-1);
        if (!name.equals(table.name()) || rows != tableRows) {
            throw invalid("row count mismatch in table " + table.name());
        }
        tables++;
        totalRows += rows;
        state = State.BETWEEN;
        return new TableEnd(name, rows);
    }

    private Event end(JsonNode node) {
        expect(State.BETWEEN, "end");
        if (node.path("tables").asLong(-1) != tables || node.path("rows").asLong(-1) != totalRows) {
            throw invalid("end marker totals do not match");
        }
        if (readLine() != null) {
            throw invalid("data after end marker");
        }
        state = State.DONE;
        return null;
    }

    private void expect(State expected, String what) {
        if (state != expected) {
            throw invalid("unexpected '" + what + "' record");
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isTextual() || value.asText().isBlank()) {
            throw BackupException.invalidDump("Invalid service dump: missing '" + field + "'");
        }
        return value.asText();
    }

    private JsonNode parse(byte[] line) {
        try {
            return mapper.readTree(line);
        } catch (JsonProcessingException ex) {
            throw invalid("malformed JSON");
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private BackupException invalid(String reason) {
        return BackupException.invalidDump("Invalid service dump at line " + lineNumber + ": " + reason);
    }

    /** One line without its terminator; {@code null} at end of stream. Empty lines are skipped. */
    private byte[] readLine() {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        while (true) {
            if (position == limit && !fill()) {
                if (line.size() == 0) {
                    return null;
                }
                lineNumber++;
                return line.toByteArray();
            }
            int start = position;
            while (position < limit && buffer[position] != '\n') {
                position++;
            }
            line.write(buffer, start, position - start);
            if (line.size() > maxLineBytes) {
                throw invalid("line exceeds " + maxLineBytes + " bytes");
            }
            if (position < limit) {
                position++;
                if (line.size() == 0) {
                    continue;
                }
                lineNumber++;
                return line.toByteArray();
            }
        }
    }

    private boolean fill() {
        try {
            int read = in.read(buffer);
            if (read <= 0) {
                return false;
            }
            position = 0;
            limit = read;
            return true;
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
