package net.bombonato.olympus.core.backup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import net.bombonato.olympus.common.backup.BackupErrorCode;
import net.bombonato.olympus.common.backup.BackupException;

class BackupArchiveTest {

    @TempDir
    Path dir;

    private static byte[] zip(Map<String, byte[]> entries) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (Map.Entry<String, byte[]> e : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(e.getKey()));
                zip.write(e.getValue());
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }

    private Map<String, BackupArchiveExtractor.Extracted> extract(byte[] zip, long maxBytes, int maxEntries)
            throws IOException {
        return new BackupArchiveExtractor(maxBytes, maxEntries).extract(new ByteArrayInputStream(zip),
                dir.resolve("out"));
    }

    private void assertRejected(byte[] zip, BackupErrorCode code) {
        assertThatThrownBy(() -> extract(zip, 1 << 20, 100)).isInstanceOfSatisfying(BackupException.class,
                ex -> assertThat(ex.code()).isEqualTo(code));
    }

    @Test
    void writerRecordsChecksumsThatTheExtractorReproduces() throws IOException {
        Path file = Files.writeString(dir.resolve("a.txt"), "hello");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (BackupArchiveWriter writer = new BackupArchiveWriter(out)) {
            writer.add("services/auth.ndjson", o -> {
                o.write('{');
                o.write("}\n".getBytes(StandardCharsets.UTF_8));
                o.close();
            });
            writer.addFile("files/t1/2026/a.txt", file);
            writer.finish("{}".getBytes(StandardCharsets.UTF_8));
            assertThat(writer.entries()).extracting(BackupManifest.Entry::name)
                    .containsExactly("services/auth.ndjson", "files/t1/2026/a.txt");
            writer.close();
        }

        Map<String, BackupArchiveExtractor.Extracted> extracted = extract(out.toByteArray(), 1 << 20, 10);

        assertThat(extracted).containsKeys("services/auth.ndjson", "files/t1/2026/a.txt", "manifest.json");
        BackupArchiveExtractor.Extracted a = extracted.get("files/t1/2026/a.txt");
        assertThat(a.size()).isEqualTo(5);
        assertThat(a.sha256()).isEqualTo("2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824");
        assertThat(Files.readString(a.path())).isEqualTo("hello");
    }

    @Test
    void zipSlipAndUnexpectedNamesAreRejected() throws IOException {
        for (String name : List.of("../evil", "files/../../evil", "/abs/path", "files\\win", "evil.txt",
                "services/Auth.ndjson", "modules/x.bin", "files/a b", "files/./x", "files/" + "d/".repeat(20) + "x",
                "x".repeat(1100))) {
            assertRejected(zip(Map.of(name, new byte[] {1})), BackupErrorCode.UNSAFE_ENTRY);
        }
    }

    @Test
    void directoryEntriesAreIgnored() throws IOException {
        Map<String, BackupArchiveExtractor.Extracted> extracted = extract(zip(new LinkedHashMap<>(Map.of(
                "files/", new byte[0], "manifest.json", "{}".getBytes(StandardCharsets.UTF_8)))), 1 << 20, 10);
        assertThat(extracted).containsOnlyKeys("manifest.json");
    }

    @Test
    void duplicateEntriesAreRejected() throws IOException {
        byte[] raw = zip(new LinkedHashMap<>(Map.of("files/aaaa", new byte[] {1},
                "files/bbbb", new byte[] {1})));
        byte[] duplicated = replace(raw, "files/bbbb", "files/aaaa");
        assertRejected(duplicated, BackupErrorCode.UNSAFE_ENTRY);
    }

    @Test
    void zipBombsAndEntryFloodsAreStopped() throws IOException {
        byte[] bomb = zip(Map.of("files/zeros", new byte[5 * 1024 * 1024]));
        assertThat(bomb.length).isLessThan(64 * 1024);
        assertThatThrownBy(() -> extract(bomb, 1024 * 1024, 10)).isInstanceOfSatisfying(BackupException.class,
                ex -> assertThat(ex.code()).isEqualTo(BackupErrorCode.TOO_LARGE));

        byte[] many = zip(Map.of("files/a", new byte[1], "files/b", new byte[1], "files/c", new byte[1]));
        assertThatThrownBy(() -> extract(many, 1 << 20, 2)).isInstanceOfSatisfying(BackupException.class,
                ex -> assertThat(ex.code()).isEqualTo(BackupErrorCode.TOO_LARGE));
    }

    @Test
    void garbageAndTruncatedArchivesAreCorrupted() throws IOException {
        assertRejected("definitely not a zip".getBytes(StandardCharsets.UTF_8), BackupErrorCode.CORRUPTED);
        byte[] valid = zip(Map.of("files/data", "some text that compresses".repeat(200).getBytes(StandardCharsets.UTF_8)));
        assertRejected(Arrays.copyOf(valid, valid.length / 3), BackupErrorCode.CORRUPTED);
        byte[] crc = valid.clone();
        crc[60] ^= 0x55;
        assertThatThrownBy(() -> extract(crc, 1 << 20, 10)).isInstanceOf(BackupException.class);
    }

    private static byte[] replace(byte[] data, String from, String to) {
        byte[] source = from.getBytes(StandardCharsets.US_ASCII);
        byte[] target = to.getBytes(StandardCharsets.US_ASCII);
        byte[] copy = data.clone();
        for (int i = 0; i + source.length <= copy.length; i++) {
            if (Arrays.equals(copy, i, i + source.length, source, 0, source.length)) {
                System.arraycopy(target, 0, copy, i, target.length);
            }
        }
        return copy;
    }
}
