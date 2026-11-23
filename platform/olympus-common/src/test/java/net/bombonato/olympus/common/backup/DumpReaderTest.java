package net.bombonato.olympus.common.backup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

class DumpReaderTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String HEADER = "{\"type\":\"header\",\"format\":\"olympus-service-dump\",\"formatVersion\":1,"
            + "\"service\":\"auth\",\"schemaVersion\":\"3\",\"meta\":{\"k\":\"v\"}}";
    private static final String TABLE = "{\"type\":\"table\",\"name\":\"t\",\"columns\":[\"a\",\"b\"]}";

    private static DumpReader reader(String text) {
        return new DumpReader(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)), MAPPER);
    }

    private static List<DumpReader.Event> readAll(String text) {
        DumpReader reader = reader(text);
        List<DumpReader.Event> events = new ArrayList<>();
        DumpReader.Event event;
        while ((event = reader.next()) != null) {
            events.add(event);
        }
        assertThat(reader.next()).isNull();
        return events;
    }

    private static void assertInvalid(String text, String fragment) {
        assertThatThrownBy(() -> readAll(text)).isInstanceOfSatisfying(BackupException.class, ex -> {
            assertThat(ex.code()).isEqualTo(BackupErrorCode.INVALID_DUMP);
            assertThat(ex.getMessage()).contains(fragment);
        });
    }

    @Test
    void readsWhatTheWriterWrites() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        DumpWriter writer = new DumpWriter(out, MAPPER);
        writer.header("auth", "3", Instant.EPOCH, Map.of("k", "v"));
        writer.beginTable("t", List.of("a", "b"));
        writer.row(new String[] {"1", null});
        writer.endTable("t", 1);
        writer.end(1, 1);

        List<DumpReader.Event> events = readAll(out.toString(StandardCharsets.UTF_8));

        assertThat(events).hasSize(4);
        assertThat(events.get(0)).isEqualTo(new DumpReader.Header("auth", "3", Map.of("k", "v")));
        assertThat(events.get(1)).isEqualTo(new DumpReader.TableStart("t", List.of("a", "b")));
        assertThat(((DumpReader.Row) events.get(2)).values()).containsExactly("1", null);
        assertThat(events.get(3)).isEqualTo(new DumpReader.TableEnd("t", 1));
    }

    @Test
    void skipsBlankLinesAndAcceptsAMissingFinalNewline() {
        String text = HEADER + "\n\n" + TABLE + "\n[\"x\",\"y\"]\n{\"type\":\"tableEnd\",\"name\":\"t\",\"rows\":1}\n"
                + "{\"type\":\"end\",\"tables\":1,\"rows\":1}";
        assertThat(readAll(text)).hasSize(4);
    }

    @Test
    void structuralErrors() {
        String end = "{\"type\":\"end\",\"tables\":0,\"rows\":0}\n";
        assertInvalid(HEADER + "\n", "truncated");
        assertInvalid("", "truncated");
        assertInvalid(TABLE + "\n", "unexpected 'table'");
        assertInvalid(HEADER + "\n[\"x\"]\n", "outside a table");
        assertInvalid(HEADER + "\n{\"type\":\"bogus\"}\n", "unknown record type");
        assertInvalid(HEADER + "\n{\"type\":\"table\",\"name\":\"t\",\"columns\":[]}\n", "without columns");
        assertInvalid(HEADER + "\n{\"type\":\"table\",\"name\":\"t\",\"columns\":[1]}\n", "invalid column");
        assertInvalid(HEADER + "\n{\"type\":\"table\",\"name\":\"t\",\"columns\":[\"a\",\"a\"]}\n", "duplicate column");
        assertInvalid(HEADER + "\n{\"type\":\"table\",\"columns\":[\"a\"]}\n", "missing 'name'");
        assertInvalid(HEADER + "\n" + TABLE + "\n[\"x\",1]\n", "non-text value");
        assertInvalid(HEADER + "\n" + TABLE + "\n{\"type\":\"tableEnd\",\"name\":\"t\",\"rows\":3}\n", "row count");
        assertInvalid(HEADER + "\n" + TABLE + "\n{\"type\":\"tableEnd\",\"name\":\"u\",\"rows\":0}\n", "row count");
        assertInvalid(HEADER + "\n{\"type\":\"end\",\"tables\":5,\"rows\":0}\n", "totals");
        assertInvalid(HEADER + "\n" + end + "{\"type\":\"end\"}\n", "after end");
        assertInvalid(HEADER + "\n" + HEADER + "\n", "unexpected 'header'");
        assertInvalid(HEADER + "\n{not json\n", "malformed JSON");
        assertInvalid(HEADER + "\n" + TABLE + "\n{\"type\":\"end\",\"tables\":0,\"rows\":0}\n", "unexpected 'end'");
    }

    @Test
    void rowErrorsNeverEchoTheValues() {
        assertThatThrownBy(() -> readAll(HEADER + "\n" + TABLE + "\n[\"s3cr3t-value\"]\n"))
                .isInstanceOfSatisfying(BackupException.class, ex -> {
                    assertThat(ex.getMessage()).contains("1 values").doesNotContain("s3cr3t");
                });
    }

    @Test
    void unsupportedFormats() {
        String wrongFormat = "{\"type\":\"header\",\"format\":\"other\",\"formatVersion\":1}\n";
        String wrongVersion = "{\"type\":\"header\",\"format\":\"olympus-service-dump\",\"formatVersion\":9}\n";
        for (String text : List.of(wrongFormat, wrongVersion)) {
            assertThatThrownBy(() -> readAll(text)).isInstanceOfSatisfying(BackupException.class,
                    ex -> assertThat(ex.code()).isEqualTo(BackupErrorCode.UNSUPPORTED_FORMAT));
        }
    }

    @Test
    void oversizedLinesAreRejected() {
        DumpReader reader = new DumpReader(new ByteArrayInputStream(("[\"" + "x".repeat(200) + "\"]\n")
                .getBytes(StandardCharsets.UTF_8)), MAPPER, 64);
        assertThatThrownBy(reader::next).isInstanceOfSatisfying(BackupException.class,
                ex -> assertThat(ex.getMessage()).contains("exceeds 64 bytes"));
    }

    @Test
    void ioFailuresPropagate() {
        InputStream broken = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("boom");
            }

            @Override
            public int read(byte[] b) throws IOException {
                throw new IOException("boom");
            }
        };
        assertThatThrownBy(() -> new DumpReader(broken, MAPPER).next()).isInstanceOf(UncheckedIOException.class);
    }

    @Test
    void writerFailuresPropagate() {
        OutputStream broken = new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                throw new IOException("disk full");
            }
        };
        DumpWriter writer = new DumpWriter(broken, MAPPER);
        assertThatThrownBy(() -> writer.end(0, 0)).isInstanceOf(UncheckedIOException.class);
    }

    @Test
    void schemaVersionsCompareNumerically() {
        assertThat(SchemaVersions.compare("10", "9")).isPositive();
        assertThat(SchemaVersions.compare("2.1", "2_1")).isZero();
        assertThat(SchemaVersions.compare("2", "2.0.1")).isNegative();
        assertThat(SchemaVersions.compare(null, "")).isZero();
        assertThat(SchemaVersions.max(Arrays.asList("1", null, " ", "3", "2.5"))).isEqualTo("3");
        assertThat(SchemaVersions.max(List.of())).isNull();
        assertThatThrownBy(() -> SchemaVersions.compare("1.a", "1")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void backupTablesValidateIdentifiers() {
        BackupTables tables = BackupTables.of("auth", "tenant", "app_user");
        assertThat(tables.contains("tenant")).isTrue();
        assertThat(tables.contains("x")).isFalse();
        assertThatThrownBy(() -> BackupTables.of("Auth", "t")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BackupTables(null, List.of("t"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BackupTables.of("auth")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BackupTables("auth", null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BackupTables.of("auth", "t; drop table x"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BackupTables("auth", Arrays.asList("t", null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BackupTables.of("auth", "t", "t")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void exceptionsCarryTheirCode() {
        BackupException ex = new BackupException(BackupErrorCode.CORRUPTED, "m", new IllegalStateException());
        assertThat(ex.code()).isEqualTo(BackupErrorCode.CORRUPTED);
        assertThat(ex.getCause()).isInstanceOf(IllegalStateException.class);
    }
}
